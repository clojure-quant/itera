;;; # Basics
;;;
;;; Server-rendered values: text, raw hiccup and markdown.  These need no
;;; client-side JavaScript.

(ns demo.showcase.basics
  (:require [itera.notebook :refer [code plot]]
            [itera.plot.text :refer [text]]
            [itera.plot.hiccup :refer [hiccup]]
            [itera.plot.md :refer [md]]))

;;; ## Text

(code (text "line one\nline two\nline three"))

;;; ## Raw hiccup

(code
 (hiccup
  [:div {:style {:padding "0.5rem"
                 :border "1px solid #cbd5e1"
                 :border-radius "0.375rem"
                 :background "#f8fafc"}}
   [:h3 {:style {:margin "0"}} "Hello from hiccup"]
   [:p "Any hiccup tree can be returned from a notebook form."]]))

;;; ## Markdown value
;;;
;;; `;;;` sections are markdown too; this shows `itera.plot.md/md` returning
;;; markdown as a value.

(code
 (md "**Bold**, *italic* and a [link](https://clojure.org).\n\n- one\n- two\n- three"))
