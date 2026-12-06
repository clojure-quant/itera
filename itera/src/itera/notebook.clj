(ns itera.notebook
  "Notebooks: namespaces evaluated form-by-form into a document.

   A notebook is a classpath resource ending in `.inb.clj` (see
   itera.notebook.discover).  Each top-level form is evaluated sequentially in
   one namespace; the form value is added to the document when it is a plot.
   Comment lines beginning with `;;;` are rendered as Markdown.

   Public helpers used from notebook source:

     (code ...)          display the body as a highlighted code block and
                         evaluate it; the body value is returned
     (plot name form)    evaluate `form` and name the plot.  A named plot's
                         editable format is stored next to the notebook as
                         `<notebook-base>.<name>.edn`.

   `eval-notebook` evaluates the whole notebook into a results atom:

     {:notebook <descriptor>
      :run-id   \"...\"
      :status   :pending|:running|:done|:error|:cancelled
      :cells    [{:index 0 :type :code|:markdown|:error
                  :code \"...\" :value ... :out \"...\" :ex <Throwable>
                  :code-displays [<forms> ...]
                  :plot? true :plot-name \"plot1\" :spec ...
                  :status :pending|:done|:error} ...]}

   Named plot formats are read from `<notebook-base>.<plot>.edn` and written
   back through the notebook UI.

   Successful evaluations are persisted with Nippy into the context's
   `:notebook-store` directory (see itera.notebook.store)."
  (:require
   [clojure.edn :as edn]
   [clojure.java.io :as io]
   [clojure.pprint :as pprint]
   [clojure.string :as str]
   [clojure.tools.reader :as reader]
   [clojure.tools.reader.reader-types :as reader-types]
   [itera.notebook.discover :as discover]
   [itera.notebook.store :as store]
   [itera.util.clj :as util]
   [itera.value.protocol :as protocol])
  (:import
   [clojure.lang IRecord]
   [java.io File StringWriter]))

;; ---------------------------------------------------------------------------
;; notebook source API
;; ---------------------------------------------------------------------------

(def ^:dynamic *code-displays*
  "When bound during notebook evaluation, an atom collecting the quoted body
   of every `code` form.  nil outside `eval-notebook`."
  nil)

(defn valid-plot-name?
  "True when NAME can safely be used in a format file name."
  [name]
  (boolean (re-matches #"[A-Za-z0-9_-]+" (str name))))

(defrecord PlotResult [plot-name value])

(defmacro plot
  "Evaluate FORM and attach the name PLOT-NAME to the plot it returns.

   (plot \"plot1\" (vegalite rows))

   The name must match `[A-Za-z0-9_-]+`; a named plot's editable format is
   persisted as `<notebook-base>.<name>.edn` next to the notebook."
  [plot-name form]
  `(let [n# (str ~plot-name)]
     (when-not (valid-plot-name? n#)
       (throw (ex-info (str "Invalid notebook plot name: " (pr-str n#))
                       {:plot-name n#})))
     (->PlotResult n# ~form)))

(defmacro code
  "Display the BODY as a highlighted code block, then evaluate it.

   The value of the last body form is returned, so `code` composes like `do`:

     (code (def rows [...]))     ; shows the code, returns the Var
     (code (vegalite rows))      ; shows the code and the returned plot

   Outside notebook evaluation (`itera.notebook/*code-displays*` unbound) this
   is just `(do ...)`."
  [& body]
  `(do
     (when itera.notebook/*code-displays*
       (swap! itera.notebook/*code-displays* conj '~body))
     ~@body))

;; ---------------------------------------------------------------------------
;; parsing
;; ---------------------------------------------------------------------------

(def ^:private eof-sentinel ::eof)

(defn- strip-markdown-prefix
  "Remove the `;;;` marker (and one following space) from a comment line."
  [line]
  (-> line
      (str/replace-first #"^\s*;;;" "")
      (str/replace-first #"^ " "")))

(defn- split-leading
  "Split the string produced by `read+string` into leading `;;;` markdown lines
   and the remaining code.  Ordinary `;` comments and blank lines before the
   first code line are ignored."
  [s]
  (loop [lines (str/split-lines (or s ""))
         markdown []]
    (if-let [line (first lines)]
      (let [trimmed (str/trim line)]
        (cond
          (str/blank? trimmed) (recur (rest lines) markdown)
          (str/starts-with? trimmed ";;;")
          (recur (rest lines) (conj markdown (strip-markdown-prefix line)))
          (str/starts-with? trimmed ";") (recur (rest lines) markdown)
          :else {:markdown markdown :code (str/join "\n" lines)}))
      {:markdown markdown :code nil})))

(defn- add-markdown [segments lines]
  (let [lines (vec (->> lines
                        (drop-while str/blank?)
                        reverse
                        (drop-while str/blank?)
                        reverse))]
    (if (empty? lines)
      segments
      (let [text (str/join "\n" lines)
            last-seg (peek segments)]
        (if (= :markdown (:type last-seg))
          (assoc-in segments [(dec (count segments)) :markdown]
                    (str (:markdown last-seg) "\n" text))
          (conj segments {:type :markdown :markdown text}))))))

(defn parse-notebook-text
  "Parse notebook source into ordered segments.

   Top-level `;;;` comment lines become `{:type :markdown :markdown ...}`
   segments; every top-level form becomes `{:type :code :code ...}`.  A reader
   error becomes a trailing `{:type :error :message ...}` segment."
  [text]
  (let [r (reader-types/source-logging-push-back-reader (or text ""))]
    (loop [segments []]
      (let [res (try
                  {:ok (reader/read+string {:eof eof-sentinel} r)}
                  (catch Throwable e {:error e}))
            [value s] (:ok res)]
        (cond
          (:error res)
          (conj segments {:type :error
                          :message (or (ex-message (:error res))
                                       (str (:error res)))})

          (= eof-sentinel value)
          (add-markdown segments (:markdown (split-leading (str s))))

          :else
          (let [{:keys [markdown code]} (split-leading (str s))
                segments (add-markdown segments markdown)]
            (recur (conj segments {:type :code :code code}))))))))

;; ---------------------------------------------------------------------------
;; format files
;; ---------------------------------------------------------------------------

(defn- notebook-base
  "Notebook file base name: `demo/study/ns.inb.clj` -> `demo/study/ns`."
  [nb]
  (str/replace (:notebook/path nb) #"\.inb\.clj$" ""))

(defn format-path
  "The File where PLOT-NAME's format EDN is stored for NB, or nil when the
   notebook is read-only (packaged in a jar or missing)."
  [nb plot-name]
  (when-let [file (:notebook/file nb)]
    (when (and file (:notebook/writable? nb) (valid-plot-name? plot-name))
      (let [base (str/replace (.getName ^File file) #"\.inb\.clj$" "")]
        (io/file (.getParentFile ^File file) (str base "." plot-name ".edn"))))))

(defn format-resource-path
  "Classpath-relative path of PLOT-NAME's format EDN."
  [nb plot-name]
  (str (notebook-base nb) "." plot-name ".edn"))

(defn read-format
  "Read PLOT-NAME's saved format for NB.

   Returns {:spec <edn> :source :file} when a format file exists and parses,
   {:spec nil :source :missing} when there is none, and
   {:spec nil :source :error :error <message>} when it is unreadable."
  [nb plot-name]
  (let [file (format-path nb plot-name)
        resource (when-not file (io/resource (format-resource-path nb plot-name)))]
    (cond
      (and file (.exists ^File file))
      (try {:spec (edn/read-string (slurp file :encoding "UTF-8")) :source :file}
           (catch Throwable e {:spec nil :source :error :error (ex-message e)}))

      resource
      (try {:spec (edn/read-string (slurp resource :encoding "UTF-8")) :source :file}
           (catch Throwable e {:spec nil :source :error :error (ex-message e)}))

      :else {:spec nil :source :missing})))

(defn write-format!
  "Write SPEC as PLOT-NAME's format EDN next to NB.

   Returns {:ok? true :path <path>} or {:ok? false :error <message>}."
  [nb plot-name spec]
  (if-let [file (format-path nb plot-name)]
    (try
      (io/make-parents file)
      (spit file (with-out-str (binding [pprint/*print-right-margin* 100]
                                 (pprint/pprint spec)))
            :encoding "UTF-8")
      {:ok? true :path (.getPath ^File file)}
      (catch Throwable e
        {:ok? false :error (ex-message e)}))
    {:ok? false
     :error "This notebook is read-only; its plot format cannot be saved."}))

;; ---------------------------------------------------------------------------
;; evaluation
;; ---------------------------------------------------------------------------

(defn- pending-cell [index segment]
  (case (:type segment)
    :markdown {:index index :type :markdown :markdown (:markdown segment)
               :status :done}
    :error {:index index :type :error :message (:message segment)
            :status :error}
    {:index index :type :code :code (:code segment) :status :pending}))

(defn- display-value?
  "True when V is a plot-like value the notebook should render.  Plain Clojure
   data (numbers, collections, vars, ...) is not displayed; records that
   implement itera-convertable and every itera-spec-plot value are."
  [v]
  (and (some? v)
       (or (satisfies? protocol/itera-spec-plot v)
           (and (instance? IRecord v)
                (satisfies? protocol/itera-convertable v)))))

(defn- declared-ns
  "The namespace symbol of the notebook's `(ns ...)` form, when present."
  [cells]
  (some (fn [cell]
          (when (= :code (:type cell))
            (try
              (let [form (read-string (:code cell))]
                (when (and (seq? form)
                           (= 'ns (first form))
                           (symbol? (second form)))
                  (second form)))
              (catch Throwable _ nil))))
        cells))

(def ^:private locks (atom {}))

(defn- notebook-lock [name]
  (or (get @locks name)
      (get (swap! locks #(if (contains? % name)
                           %
                           (assoc % name (Object.))))
           name)))

(defn- fresh-namespace!
  "Create an empty namespace referred to clojure.core, replacing any previous
   evaluation of the same notebook."
  [ns-sym]
  (when (find-ns ns-sym)
    (remove-ns ns-sym))
  (let [n (create-ns ns-sym)]
    (binding [*ns* n]
      (clojure.core/refer-clojure))
    n))

(defn- plot-info
  "Spec information for a plot value.  Named plots read their format file;
   unnamed spec plots fall back to `default-spec`."
  [nb plot-name v]
  (let [spec? (satisfies? protocol/itera-spec-plot v)
        dflt (when spec? (protocol/default-spec v))]
    (if plot-name
      (let [{:keys [spec source error]} (read-format nb plot-name)]
        (cond-> {:spec (if (and (= source :file) (some? spec)) spec dflt)
                 :spec-source (if (= source :file) :file :default)}
          error (assoc :spec-error error)))
      {:spec dflt :spec-source :default})))

(defn- cancel-requested? [results-a run-id]
  (let [{:keys [current-run-id cancel-requested?]} @results-a]
    (or cancel-requested? (not= run-id current-run-id))))

(defn- eval-cell!
  "Evaluate one code cell, writing the result into RESULTS-A.

   *ns* is bound by the caller for the whole run so an `(ns ...)` form in one
   cell carries over to the following cells."
  [nb results-a run-id index code]
  (let [displays (atom [])
        out (StringWriter.)
        result (binding [*out* out
                         *code-displays* displays]
                 (try
                   {:value (load-string code)}
                   ;; load-string wraps runtime failures in a CompilerException;
                   ;; surface the actual cause in the notebook.
                   (catch Throwable e {:ex (util/root-cause e)})))
        {:keys [value ex]} result
        [plot-name value] (if (instance? PlotResult value)
                            [(:plot-name value) (:value value)]
                            [nil value])
        plot? (display-value? value)
        info (when (and plot? (satisfies? protocol/itera-spec-plot value))
               (plot-info nb plot-name value))]
    (when (= run-id (:current-run-id @results-a))
      (swap! results-a
             update-in [:cells index]
             merge
             (cond-> {:status (if ex :error :done)
                      :value value
                      :out (str out)
                      :code-displays @displays
                      :plot? plot?
                      :plot-name plot-name}
               ex (assoc :ex ex)
               (not ex) (dissoc :ex))
             info))
    nil))

(defn- current-run? [results-a run-id]
  (= run-id (:current-run-id @results-a)))

(defn- eval-into! [ctx nb results-a run-id]
  (let [cells (:cells @results-a)
        code-cells (filter #(= :code (:type %)) cells)
        derived-ns (some-> (:notebook/ns nb) symbol)
        ns-sym (or (declared-ns cells) derived-ns)]
    (locking (notebook-lock (:notebook/name nb))
      (try
        (when (current-run? results-a run-id)
          (swap! results-a assoc :status :running))
        (let [ns-obj (do
                       ;; Remove stale definitions from a previous run of the
                       ;; same notebook, including a declared ns that differs
                       ;; from the descriptor's ns.
                       (when (and derived-ns (not= derived-ns ns-sym)
                                  (find-ns derived-ns))
                         (remove-ns derived-ns))
                       (fresh-namespace! ns-sym))]
          (binding [*ns* ns-obj]
            (doseq [{:keys [index code]} code-cells]
              (if (cancel-requested? results-a run-id)
                (throw (ex-info "notebook cancelled" {::cancelled true}))
                (eval-cell! nb results-a run-id index code)))))
        (when (current-run? results-a run-id)
          (swap! results-a assoc
                 :status :done
                 :calculated-at (store/calculated-at-now))
          (let [saved (store/save-results! ctx nb @results-a)]
            (when-not (:ok? saved)
              (swap! results-a assoc :store-error (:error saved)))))
        (catch Throwable e
          (when (current-run? results-a run-id)
            (if (::cancelled (ex-data e))
              (swap! results-a assoc :status :cancelled)
              (swap! results-a assoc :status :error :error e))))))))

(defn- new-run-id []
  (str (java.util.UUID/randomUUID)))

(defn- initial-results [nb run-id]
  (let [segments (parse-notebook-text (:notebook/content nb))]
    {:notebook nb
     :run-id run-id
     :current-run-id run-id
     :status :pending
     :cells (mapv pending-cell (range) segments)}))

(defn resolve-notebook
  "Resolve NB (a descriptor map or notebook name string) to a fresh descriptor.
   Throws when the notebook is not on the classpath."
  [nb]
  (if (map? nb)
    (discover/refresh nb)
    (let [found (discover/find-notebook nb)]
      (when-not found
        (throw (ex-info (str "Notebook not found: " nb) {:notebook nb})))
      (discover/refresh found))))

(defn eval-notebook
  "Evaluate a notebook synchronously and return RESULTS-A:

   (eval-notebook nb)
   (eval-notebook nb results-a)
   (eval-notebook ctx nb results-a)

   NB is a descriptor map or a notebook name.  The results atom is reset to
   the pending cells before evaluation starts, so a watching UI streams each
   result as it arrives.  On success the results are persisted to the
   context's notebook store (see itera.notebook.store)."
  ([nb] (eval-notebook {} nb (atom nil)))
  ([nb results-a] (eval-notebook {} nb results-a))
  ([ctx nb results-a]
   (let [nb (resolve-notebook nb)
         run-id (new-run-id)]
     (reset! results-a (initial-results nb run-id))
     (eval-into! ctx nb results-a run-id)
     results-a)))

(defn eval-notebook-async
  "Like `eval-notebook`, but runs the evaluation in a future so an HTTP render
   does not block.  Returns RESULTS-A immediately.

   (eval-notebook-async nb results-a)
   (eval-notebook-async ctx nb results-a)"
  ([nb results-a] (eval-notebook-async {} nb results-a))
  ([ctx nb results-a]
   (let [nb (resolve-notebook nb)
         run-id (new-run-id)]
     (reset! results-a (initial-results nb run-id))
     (future (eval-into! ctx nb results-a run-id))
     results-a)))

(defn- refresh-named-specs
  "Re-read named plots' format files so an edited format is shown even when the
   cell values come from the cache."
  [nb cell]
  (let [v (:value cell)]
    (if (and (some? v)
             (:plot-name cell)
             (satisfies? protocol/itera-spec-plot v))
      (merge cell (plot-info nb (:plot-name cell) v))
      cell)))

(defn load-cached-results
  "Load NB's cached results from CTX's notebook store, or nil when there is no
   valid cache.  Named plot formats are refreshed from their EDN files."
  [ctx nb]
  (when-let [results (store/load-results ctx nb)]
    (update results :cells #(mapv (partial refresh-named-specs nb) %))))

(defn cancel-notebook!
  "Ask a running evaluation to stop before its next form."
  [results-a]
  (swap! results-a assoc :cancel-requested? true)
  results-a)

(defn set-cell-spec!
  "Persist a cell's edited plot spec.

   A named plot writes `<notebook-base>.<name>.edn`; an unnamed plot only
   updates the in-memory cell.  Returns {:ok? ...}."
  [nb results-a cell-index spec]
  (let [cell (get-in @results-a [:cells cell-index])
        plot-name (:plot-name cell)
        res (if plot-name
              (write-format! nb plot-name spec)
              {:ok? true})]
    (swap! results-a update-in [:cells cell-index]
           assoc
           :spec spec
           :spec-source (if (and plot-name (:ok? res) (format-path nb plot-name))
                          :file
                          :memory)
           :spec-error (when-not (:ok? res) (:error res)))
    res))

;; ---------------------------------------------------------------------------
;; convenience
;; ---------------------------------------------------------------------------

(defn available-notebooks
  "All discovered notebooks, sorted by name."
  []
  (discover/available-notebooks))

(defn find-notebook [nb-or-name]
  (discover/find-notebook nb-or-name))

(comment
  (def nb (find-notebook "demo.study.ns.inb"))
  (parse-notebook-text (:notebook/content nb))
  (def results (eval-notebook nb))
  (:status @results)
  (map (juxt :type :status) (:cells @results)))
