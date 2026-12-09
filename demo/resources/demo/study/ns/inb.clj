;;; # Study notebook
;;;
;;; A notebook is a namespace discovered from the classpath.  Every top-level
;;; form is evaluated in order; plot values become part of the document.
;;;
;;; Comment lines starting with `;;;` (like these) are rendered as Markdown.
;;; `itera.notebook/code` shows its body as a highlighted code block and then
;;; evaluates it.

(ns demo.study.ns
  (:require [itera.notebook :refer [code plot]]
            [itera.plot.vega :refer [vegalite]]
            [itera.plot.rtable :refer [rtable]]
            [itera.plot.highcharts :refer [highchart]]))

;;; The first code block defines the data used by the plots below.  Its value
;;; is a Var, which the notebook does not display -- only the code is shown.

(code
 (def study-rows
   [{:week 1 :value 12.0}
    {:week 2 :value 15.5}
    {:week 3 :value 14.0}
    {:week 4 :value 19.5}
    {:week 5 :value 22.0}
    {:week 6 :value 18.0}
    {:week 7 :value 25.5}
    {:week 8 :value 28.0}]))

;;; ## plot1
;;;
;;; A named plot keeps an editable format next to the notebook:
;;; `demo/study/ns/plot1.edn`.  Use **Edit format** below to change it.

(plot "plot1" (vegalite study-rows))

;;; ## A table of the same data

(code (rtable study-rows))

;;; ## The same data as a Highcharts line chart
;;;
;;; The value returned by `code` is a plot record, so the highlight.js code
;;; block and the chart are both shown.

(code
 (highchart
  {:chart {:type "line" :animation false}
   :title {:text "Study values"}
   :xAxis {:categories (mapv #(str "W" (:week %)) study-rows)}
   :yAxis {:title {:text "value"}}
   :series [{:name "Value" :data (mapv :value study-rows)}]
   :credits {:enabled false}
   :style {:width "100%" :height "100%"}}))
