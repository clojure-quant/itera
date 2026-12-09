;;; # Chart showcase
;;;
;;; One notebook can mix every plot viewer registered on the classpath.  Each
;;; form below returns a plot record, so the notebook shows the code and the
;;; chart.

(ns demo.showcase.charts
  (:require [itera.notebook :refer [code plot]]
            [itera.plot.echarts :refer [echarts]]
            [itera.plot.highcharts :refer [highchart]]
            [itera.plot.plotly :refer [plotly]]
            [itera.plot.vega :refer [vegalite]]
            [itera.plot.cytoscape :refer [cytoscape]]))

;;; ## ECharts

(code
 (echarts
  {:xAxis {:type "category" :data ["Mon" "Tue" "Wed" "Thu" "Fri" "Sat" "Sun"]}
   :yAxis {:type "value"}
   :series [{:data [150 230 224 218 135 147 260]
             :type "line"
             :smooth true}]
   :style {:width "100%" :height "100%"}}))

;;; ## Highcharts

(code
 (highchart
  {:chart {:type "column" :animation false}
   :title {:text "Quarterly sales"}
   :xAxis {:categories ["Q1" "Q2" "Q3" "Q4"]}
   :yAxis {:title {:text "Revenue"}}
   :series [{:name "2025" :data [42 58 61 77]}
            {:name "2026" :data [51 63 70 88]}]
   :credits {:enabled false}
   :style {:width "100%" :height "100%"}}))

;;; ## Plotly

(code
 (plotly
  [{:x [1 2 3 4 5]
    :y [10 15 13 17 21]
    :mode "lines+markers"
    :type "scatter"
    :name "sensor A"}]))

;;; ## Vega-Lite
;;;
;;; The chart specification is the named plot's editable format, stored in
;;; `demo/showcase/charts/vega-bars.edn`.

(plot
 "vega-bars"
 (vegalite
  [{:category "A" :amount 28}
   {:category "B" :amount 55}
   {:category "C" :amount 43}
   {:category "D" :amount 91}]))

;;; ## Cytoscape

(code
 (cytoscape
  {:elements
   {:nodes [{:data {:id "a" :label "A"}}
            {:data {:id "b" :label "B"}}
            {:data {:id "c" :label "C"}}
            {:data {:id "d" :label "D"}}]
    :edges [{:data {:id "ab" :source "a" :target "b"}}
            {:data {:id "bc" :source "b" :target "c"}}
            {:data {:id "cd" :source "c" :target "d"}}]}
   :layout {:name "circle"}
   :style {:width "100%" :height "100%"}}))
