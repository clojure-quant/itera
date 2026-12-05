(ns itera.md
  "Markdown rendering for notebook `;;;` sections.

   Kept in the itera project (rather than itera.plot.md, which lives in the
   plot extension) so notebooks render without depending on the plot project.
   Notebooks already evaluate arbitrary Clojure, so inline HTML is allowed."
  (:require
   [commonmark-hiccup.core :as commonmark]
   [dev.onionpancakes.chassis.core :as chassis]))

(def head
  "Stylesheet for rendered notebook markdown."
  [[:style
    ".itera-md { line-height: 1.5; max-width: 60rem; }
     .itera-md h1, .itera-md h2, .itera-md h3 { margin: 1rem 0 0.5rem; }
     .itera-md pre { background: #f6f8fa; padding: 0.75rem; overflow: auto; border-radius: 0.375rem; }
     .itera-md code { background: #f0f2f5; padding: 0 0.25rem; border-radius: 0.25rem; font-family: ui-monospace, SFMono-Regular, Menlo, monospace; }
     .itera-md pre code { background: none; padding: 0; }
     .itera-md blockquote { margin-left: 0; padding-left: 0.75rem; border-left: 4px solid #ccc; color: #555; }
     .itera-md table { border-collapse: collapse; }
     .itera-md th, .itera-md td { border: 1px solid #ccc; padding: 0.25rem 0.6rem; }"]])

(defn render
  "Render markdown source to hiccup wrapped in an `.itera-md` container."
  [markdown]
  [:div {:class "itera-md"}
   (chassis/raw (commonmark/markdown->html (str (or markdown ""))))])
