(ns itera.plot.default-export-test
  "Regression test for squint 0.14.208+ JS reserved-word munging.

   hyper 0.4.0 compiles each `h/defc` with squint; an ES-module default export
   reached via `alias/default` compiles to `alias.default$`, which is undefined
   at runtime (\"... .default$ is not a function\").  `(.-default alias)` is the
   supported escape hatch.  This test inspects the squint-compiled JS in the
   component registry so the munging regression is caught on the JVM, without a
   browser."
  (:require
   [clojure.test :refer [deftest is testing]]
   [hyper.component :as component]
   [itera.plot.cheetah]
   [itera.plot.cytoscape]
   [itera.plot.highcharts]
   [itera.plot.plotly]
   [itera.plot.vega]))

(def tags
  ["itera-vega-embed"
   "itera-cheetah"
   "itera-cytoscape"
   "itera-plotly"
   "itera-highchart"
   "itera-highstock"])

(deftest default-exports-not-munged-test
  (doseq [tag tags]
    (testing tag
      (let [js (:js (get @component/registry* tag))]
        (is (string? js) (str tag " is registered with squint-compiled JS"))
        (is (not (re-find #"default\$" js))
            (str tag " must not contain squint-munged `default$`"))
        (is (re-find #"\.default" js)
            (str tag " must reach the ES default export via `.default`"))))))
