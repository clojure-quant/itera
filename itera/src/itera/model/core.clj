(ns itera.model.core
  (:require
   [clojure.string :as string]
   [missionary.core :as m]
   [itera.util.clj :as util]
   [itera.model.formula :as f]
   [itera.value.protocol]
   [itera.plot.exception :as plot-ex]))

(defn node-dict [{:keys [nodes edges] :as persistent-data}]
  (->> nodes
       (map (juxt :id identity))
       (into {})))

(defn add-node! [{:keys [node-dict-a]} node]
  (swap! node-dict-a assoc (:id node) node))

(defn get-node [{:keys [node-dict-a]} node-id]
  (get @node-dict-a node-id))

(defn create-value-node [{:keys [id value] :as persistent}]
  (let [value-a (atom value)
        out (m/signal (m/watch value-a))]
    (assoc persistent
           :value-a value-a
           :out out)))

(defn inputs-for-formula [edges formula-id]
  (->> edges
       (filter #(= formula-id (:target-node %)))
       (map (juxt :target-port :source-node))
       (into {})))

(defn formula-topo-order
  "Return the model's formula nodes in dependency order: every formula follows
   the formula nodes feeding it.  Model-file order is preserved among
   independent nodes.  On a cycle or unresolved dependency the remaining nodes
   are appended in model order instead of throwing, matching itera's tolerance
   for partially-connected graphs."
  [{:keys [nodes edges]}]
  (let [formula-nodes (filter #(= :formula (:type %)) nodes)
        formula-ids (set (map :id formula-nodes))
        deps (reduce (fn [m e]
                       (let [source (:source-node e)
                             target (:target-node e)]
                         (if (and (contains? formula-ids source)
                                  (contains? formula-ids target))
                           (update m target (fnil conj #{}) source)
                           m)))
                     {}
                     edges)]
    (loop [done #{} out [] remaining formula-nodes]
      (if (empty? remaining)
        out
        (let [ready (filter (fn [n] (every? done (get deps (:id n) #{}))) remaining)]
          (if (empty? ready)
            (into out remaining)
            (let [ready-ids (set (map :id ready))]
              (recur (into done ready-ids)
                     (into out ready)
                     (filterv (fn [n] (not (contains? ready-ids (:id n)))) remaining)))))))))

; no value

(defrecord no-val [message-text ex]
  itera.value.protocol/itera-convertable
  (to-hiccup [v]
    [:div
     (when-let [t (:message-text v)]
       [:p t])
     (when-let [ex (:ex v)]
       (->  ex
            (plot-ex/exception->data)
            (plot-ex/exception->hiccup)))]))

(defn create-no-val [message-text]
  (no-val. message-text nil))

(defn create-calculation-exception [ex]
  (no-val. "exception when running the formula" ex))

(defn is-no-val? [v]
  (instance? no-val v))

(defn clj-calculate [ctx f input-flows]
  (let [input-f (if (seq input-flows)
                  (apply m/latest vector input-flows)
                  ;; a formula without inputs still runs once, as a flow
                  (m/seed [[]]))
        formula-result-f (m/ap
                          (m/amb (create-no-val "init"))
                          (let [args-vec (seq (m/?> input-f))]
                            (if (some is-no-val? args-vec)
                              (first (filter is-no-val? args-vec))
                              (try
                                (m/? (m/via m/cpu (f/run-formula ctx f args-vec)))
                                (catch Exception ex
                                  (create-calculation-exception ex))))))
        formula-result-f-wrapped (->> formula-result-f
                                      (m/reductions (fn [r v] v) (create-no-val "init2"))
                                      (m/relieve {})
                                      (m/signal))]
    formula-result-f-wrapped))

(defn create-formula-node [{:keys [ctx graph-ns edges-a] :as r} {:keys [id code] :as persistent}]
  (let [input-dict (inputs-for-formula @edges-a id)
        input-flow-dict (->> input-dict
                             (keep (fn [[arg node-id]]
                                     (when-let [out (:out (get-node r node-id))]
                                       [arg out])))
                             (into {}))
        compiled (util/compile-formula graph-ns code)
        {:keys [fn args ctx? value flow?] :as formula} (f/create-formula compiled)
        args-vec (f/args-val formula input-flow-dict)
        missing-args (->> (or args [])
                          (remove #(contains? input-flow-dict %))
                          (map str))
        persistent (assoc persistent :args (vec (or args [])) :formula formula)]
    (cond
      ; compilation failed: surface the exception on :out
      (:ex compiled) (assoc persistent
                           :out (m/seed [(create-calculation-exception (:ex compiled))]))

      ; a value that is a flow
      (and flow? value) (assoc persistent
                               :out value)

      ; a function that does not compile (or is not a function)
      (nil? fn) persistent

      ; no named arguments (zero-arg or ctx-only): a flow computed once,
      ; like any other formula - never run it eagerly while building the runner
      (empty? args) (assoc persistent
                           :out (clj-calculate ctx formula []))

      ; not all inputs are connected: surface the missing arg(s) on :out
      (nil? args-vec) (assoc persistent
                             :out (m/seed [(create-no-val
                                            (str "unconnected input: "
                                                 (string/join ", " missing-args)))]))
      :else  (assoc persistent
                    :out (clj-calculate ctx formula args-vec)))))

(defn update-formula-node!
  "Recompute a formula node in place (the same :node-dict-a key), mirroring
   create-formula-node's rules so an existing node is never duplicated.  Uses
   the node's current :code and the current :edges-a / upstream :out flows."
  [r node-id]
  (when-let [node (get-node r node-id)]
    (let [updated (create-formula-node r node)]
      (swap! (:node-dict-a r) assoc node-id updated)
      updated)))

(defn create-runner [ctx {:keys [nodes edges ns-data] :as persistent-data}]
  (let [graph-ns (str "itera.user." (:graph/name persistent-data))
        ns-data  (if (nil? ns-data)
                   (util/create-workbook-ns-code graph-ns (or (:requires ctx) []))
                   ns-data)
        ns-eval  (util/clj-eval-raw ns-data)
        this  {:graph-ns graph-ns
               :ns-data ns-data
               :ns-eval ns-eval
               :ctx ctx
               :node-dict-a (atom {})
               :edges-a (atom edges)}
        value-nodes (->> nodes
                         (filter #(= :value (:type %))))
        _ (doall (map (comp  #(add-node! this %) create-value-node) value-nodes))
        formula-nodes (formula-topo-order persistent-data)
        _ (doall (map (comp  #(add-node! this %) #(create-formula-node this %)) formula-nodes))]
    this))



(defn reset-input! [runner node-id new-value]
  (if-let [node (get-node runner node-id)]
    (reset! (:value-a node) new-value)
    (throw (ex-info (str "cannot reset non-existing input cell" node-id) {:node-id node-id}))))

(defn swap-input! [runner node-id f & args]
  (if-let [node (get-node runner node-id)]
    (apply swap! (:value-a node) f args)
    (throw (ex-info (str "cannot swap non-existing input cell" node-id) {:node-id node-id}))))

(defn- take-first-val [f]
  ; flows dont implement deref
  (m/eduction
   (remove is-no-val?)
   (take 1)
   f))

(defn- current-v
  "gets the first valid value from the flow"
  [f]
  (m/reduce (fn [r v]
              ;(println "current v: " v " r: " r)
              v) nil
            (take-first-val f)))

(defn get-snapshot [r id]
  (-> (get-node r id)
      :out
      (current-v)
      (m/?)))


(comment

  (inputs-for-formula [{:id "e-1" :source-node "a-node" :source-port "out"
                        :target-node "sum" :target-port "a"}
                       {:id "e-2" :source-node "b-node" :source-port "out"
                        :target-node "sum" :target-port "b"}] "sum")


   ; 
  )