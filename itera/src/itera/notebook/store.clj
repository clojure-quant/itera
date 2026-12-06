(ns itera.notebook.store
  "Nippy persistence for evaluated notebooks.

   Results are stored as gzip-compressed Nippy files named
   `<notebook-name>.nippy.gz` in the `:notebook-store` directory of the
   application context (`/tmp/itera-notebook-store` when absent).

   Before freezing, unrenderable/unfreezable values are removed from the
   snapshot so a notebook containing Vars, functions or other references can
   still be cached.  On load, the caller re-attaches the current notebook
   descriptor."
  (:require
   [clojure.java.io :as io]
   [taoensso.nippy :as nippy])
  (:import
   [java.io ByteArrayOutputStream File]
   [java.nio.file CopyOption Files StandardCopyOption]
   [java.time Instant]
   [java.util.zip GZIPInputStream GZIPOutputStream]))

(def default-dir
  "Notebook store directory used when the context has no `:notebook-store`."
  "/tmp/itera-notebook-store")

(defn store-dir
  "The notebook store directory for CTX (a File)."
  [ctx]
  (io/file (or (:notebook-store ctx) default-dir)))

(defn results-file
  "The File holding NB's cached results."
  [ctx nb]
  (io/file (store-dir ctx) (str (:notebook/name nb) ".nippy.gz")))

(defn calculated-at-now
  "ISO-8601 instant string used as the results' `:calculated-at`."
  []
  (str (Instant/now)))

;; ---------------------------------------------------------------------------
;; gzip + nippy
;; ---------------------------------------------------------------------------

(defn- write-gz! [^File file payload]
  (with-open [out (GZIPOutputStream. (io/output-stream file))]
    ;; gzip already compresses; disable Nippy's own compressor.
    (.write out (nippy/freeze payload {:compressor nil}))))

(defn- read-gz [^File file]
  (with-open [in (GZIPInputStream. (io/input-stream file))
              baos (ByteArrayOutputStream.)]
    (io/copy in baos)
    (nippy/thaw (.toByteArray baos))))

(defn- move-into-place! [^File tmp ^File file]
  (let [tmp-path (.toPath tmp)
        path (.toPath file)]
    (try
      (Files/move tmp-path path
                  (into-array CopyOption [StandardCopyOption/REPLACE_EXISTING
                                          StandardCopyOption/ATOMIC_MOVE]))
      (catch Exception _
        (Files/move tmp-path path
                    (into-array CopyOption [StandardCopyOption/REPLACE_EXISTING]))))))

;; ---------------------------------------------------------------------------
;; serializable snapshot
;; ---------------------------------------------------------------------------

(defn- reference-value?
  "Values that are identities rather than data; they cannot be thawed back."
  [v]
  (or (instance? clojure.lang.Var v)
      (instance? clojure.lang.Namespace v)
      (instance? clojure.lang.Atom v)
      (instance? clojure.lang.Ref v)
      (instance? clojure.lang.Agent v)
      (instance? Class v)
      (instance? Thread v)
      (fn? v)))

(defn- unthawable?
  "True when a thawed value contains Nippy's marker for unsupported data."
  [x]
  (cond
    (and (map? x) (or (contains? x :nippy/unthawable)
                      (contains? x :nippy/unfreezable))) true
    (map? x) (boolean (some unthawable? (vals x)))
    (coll? x) (boolean (some unthawable? x))
    :else false))

(defn- persistable-value
  "V when V survives a Nippy round trip, else nil."
  [v]
  (when-not (reference-value? v)
    (try
      (when-not (unthawable? (nippy/thaw (nippy/freeze v {:compressor nil})))
        v)
      (catch Throwable _ nil))))

(defn- prepare-cell [cell]
  (let [cell (if-let [ex (:ex cell)]
               (-> cell
                   (dissoc :ex)
                   (assoc :error-message (or (ex-message ex) (str ex))
                          :error-class (.getName (class ex))))
               cell)
        v (:value cell)]
    (if (some? v)
      (if-let [stored (persistable-value v)]
        (assoc cell :value stored)
        (-> cell
            (dissoc :value)
            (assoc :plot? false :value-omitted? true)))
      cell)))

(defn prepare-results
  "Build the cacheable snapshot of RESULTS: drop the descriptor, run state and
   exceptions, and remove values Nippy cannot round-trip."
  [results]
  (-> results
      (dissoc :notebook :ex :error :run-id :current-run-id
              :cancel-requested? :store-error)
      (update :cells #(mapv prepare-cell (or % [])))
      (assoc :calculated-at (or (:calculated-at results) (calculated-at-now))
             :cached? false)))

;; ---------------------------------------------------------------------------
;; public API
;; ---------------------------------------------------------------------------

(defn save-results!
  "Persist RESULTS for NB under the context's notebook store.

   Returns {:ok? true :path <path>} or {:ok? false :error <message>}."
  [ctx nb results]
  (let [file (results-file ctx nb)
        tmp (io/file (str (.getPath ^File file) ".tmp"))]
    (try
      (io/make-parents file)
      (write-gz! tmp (prepare-results results))
      (move-into-place! tmp file)
      {:ok? true :path (.getPath ^File file)}
      (catch Throwable e
        (try
          (io/delete-file tmp true)
          (catch Throwable _ nil))
        {:ok? false :error (or (ex-message e) (str e))}))))

(defn load-results
  "Load NB's cached results, or nil when the file is missing or unreadable.

   The returned map has :cached? true, :status :done and the current notebook
   descriptor attached."
  [ctx nb]
  (let [file (results-file ctx nb)]
    (when (and (.exists ^File file) (.isFile ^File file))
      (try
        (let [results (read-gz file)]
          (when (and (map? results) (vector? (:cells results)))
            (assoc results
                   :notebook nb
                   :cached? true
                   :status :done
                   :run-id nil
                   :current-run-id nil)))
        (catch Throwable _ nil)))))

(defn delete-results!
  "Remove NB's cached results, if any."
  [ctx nb]
  (io/delete-file (results-file ctx nb) true)
  nil)