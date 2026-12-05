(ns itera.notebook-ui.code
  "highlight.js client component for notebook code blocks.

   The component reads its `code` observed attribute, writes it as the text of
   the `<code>` element, and highlights it with highlight.js from esm.sh."
  (:require
   [hyper.core :as h]))

(h/defc itera-code
  "Highlighted code block.  Observed attrs: code, lang."
  {:require [["https://esm.sh/highlight.js@11.11.1" :as hljs]]}
  [{:keys [code lang]}]
  (render
   [:div
    ;; Inlined (not a Var reference) because defc compiles only the component
    ;; body; other namespace vars are unavailable in the client module.
    [:style ".hljs{display:block;overflow-x:auto;padding:0.6rem 0.7rem;background:#f6f8fa;border:1px solid #e2e8f0;border-radius:0.375rem;font-family:ui-monospace,SFMono-Regular,Menlo,Consolas,monospace;font-size:0.8rem;line-height:1.45;margin:0}
     .hljs-comment,.hljs-quote{color:#6e7781;font-style:italic}
     .hljs-keyword,.hljs-selector-tag,.hljs-literal,.hljs-type{color:#cf222e}
     .hljs-string,.hljs-doctag,.hljs-regexp{color:#0a3069}
     .hljs-number,.hljs-built_in{color:#0550ae}
     .hljs-title,.hljs-section,.hljs-function,.hljs-name{color:#8250df}
     .hljs-attr,.hljs-attribute,.hljs-variable,.hljs-template-variable{color:#953800}
     .hljs-symbol,.hljs-bullet,.hljs-link{color:#0a3069}
     .hljs-meta{color:#6e7781}
     .hljs-deletion{background:#ffd7d5}
     .hljs-addition{background:#dafbe1}"]
    [:pre {:style {:margin "0" :padding "0" :background "transparent"}}
     [:code {:class (str "language-" (or lang "clojure"))}
      (str (or code ""))]]])
  (mount [root]
    (when-let [el (.querySelector root "code")]
      (let [highlight (.-highlightElement (.-default hljs))
            host (.-host (.getRootNode root))]
        (set! (.-textContent el) (or (.getAttribute host "code") ""))
        (when highlight
          (.call highlight highlight el)))))
  (update [root]
    (when-let [el (.querySelector root "code")]
      (let [highlight (.-highlightElement (.-default hljs))
            host (.-host (.getRootNode root))]
        (set! (.-textContent el) (or (.getAttribute host "code") ""))
        (when (and highlight (.hasAttribute el "data-highlighted"))
          (.removeAttribute el "data-highlighted"))
        (when highlight
          (.call highlight highlight el))))))

(defn code-ui
  "Render CODE as a highlighted block.  opts: {:lang <highlight.js language>}."
  ([code] (code-ui code nil))
  ([code {:keys [lang]}]
   (itera-code {:code (str (or code ""))
                :lang (or lang "clojure")})))
