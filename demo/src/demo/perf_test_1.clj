(ns demo.perf-test-1
  "Starts perf-test-1 headlessly and measures input-set latency and the
   time until the shown output cell reaches 800."
  (:require
   [itera.model.ui :as ui]))

(def ctx {:itera/model-path "../models"})

(def input-node-id "input-node")
(def formula-node-id "formula-node")

(defn- now-ms []
  (/ (System/nanoTime) 1e6))

(defn- cell-value [this node-id]
  (some-> (ui/get-atom this node-id) deref))

(defn- wait-for-cell [this node-id pred timeout-ms]
  (let [deadline (+ (now-ms) timeout-ms)]
    (loop []
      (let [v (cell-value this node-id)]
        (cond
          (pred v) v
          (> (now-ms) deadline)
          (throw (ex-info "timed out waiting for cell value"
                          {:node-id node-id :last v :timeout-ms timeout-ms}))
          :else (do (Thread/sleep 10) (recur)))))))

(def this (ui/start-model ctx "perf-test-1"))

(when (nil? this)
  (throw (ex-info "model file not found"
                  {:model-path (:itera/model-path ctx)
                   :model "perf-test-1"})))

(let [_ (wait-for-cell this formula-node-id #(= 100 %) 20000)
      t0 (now-ms)
      _ (ui/set-node-value this input-node-id {:n 8})
      t-set (now-ms)
      _ (wait-for-cell this formula-node-id #(= 800 %) 20000)
      t-out (now-ms)
      set-ms (- t-set t0)
      out-ms (- t-out t0)]
  (println "perf-test-1: initial 1 -> 100 observed")
  (println (format "set input to 8 took: %.1f ms" set-ms))
  (println (format "output cell 100 -> 800 took: %.1f ms" out-ms))
  (println (if (< set-ms 1000)
             "input set returned before the calculation finished (non-blocking)"
             "input set blocked until the calculation finished (blocking)")))

(ui/stop-model this)