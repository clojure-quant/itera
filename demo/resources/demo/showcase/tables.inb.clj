;;; # Table showcase
;;;
;;; Tables are plots too.  rtable, aggrid and fipp all render notebook values;
;;; named plots can keep their column/format specs in EDN files next to the
;;; notebook.

(ns demo.showcase.tables
  (:require [itera.notebook :refer [code plot]]
            [itera.plot.rtable :refer [rtable]]
            [itera.plot.aggrid :refer [aggrid]]
            [itera.plot.fipp :refer [fipp]]))

(code
 (def people
   [{:name "Ada" :age 36 :team "research"}
    {:name "Grace" :age 45 :team "compilers"}
    {:name "Alan" :age 41 :team "research"}
    {:name "Barbara" :age 38 :team "systems"}]))

;;; ## rtable with a saved column format
;;;
;;; The format lives in `demo/showcase/tables.people.edn`.

(plot "people" (rtable people))

;;; ## Plain rtable (columns inferred from the data)

(code (rtable people))

;;; ## aggrid with a saved column-definition format
;;;
;;; The format lives in `demo/showcase/tables.cars.edn`.

(plot
 "cars"
 (aggrid
  [{"make" "Toyota" "model" "Celica" "price" 35000}
   {"make" "Ford" "model" "Mondeo" "price" 32000}
   {"make" "Porsche" "model" "Boxter" "price" 72000}]))

;;; ## fipp pretty printer (its default format has no file)

(code (fipp {:a 1 :b [2 3 4] :c {:nested true} :d (range 10)}))
