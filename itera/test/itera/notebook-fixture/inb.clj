;;; # Fixture notebook
;;;
;;; Used by itera.notebook-test to exercise discovery and evaluation.

(ns itera.notebook-fixture
  (:require [itera.notebook :refer [code plot]]))

(code (def fixture-value 40))

(+ fixture-value 2)

(throw (ex-info "fixture boom" {}))

(println "after the error")

(code (+ fixture-value 2))
