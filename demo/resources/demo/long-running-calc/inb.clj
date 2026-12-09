;;; # Long-running calculation
;;;
;;; This notebook blocks for 30 seconds and then returns its value.
;;;
;;; The first open evaluates and stores the result in the notebook store
;;; (`/tmp/itera-notebook-store` by default).  Opening the notebook again
;;; shows the cached result immediately; **Re-run** forces a fresh 30 second
;;; calculation.

(ns demo.long-running-calc
  (:require [itera.notebook :refer [code]]
            [itera.plot.text :refer [text]]))

(code
 (do
   (Thread/sleep 30000)
   (text "42")))