(ns itera.value.ui
  "Shared plot rendering for model cells and notebook cells.

   `plot-view` renders one value inside a resizable container: spec plots go
   through itera-spec-plot, paged plots through itera-page-plot, and everything
   else through itera.value.converter."
  (:require
   [itera.model-ui.container :as container]
   [itera.value.converter :as converter]
   [itera.value.protocol :as protocol]))

(defn plot-view
  "Render V in the container bound to WINDOW-A.

   PAGE-A is required for values implementing itera-page-plot; the caller
   seeds it with `protocol/init-page`.  Spec plots use SPEC (nil is fine for
   plots whose renderer tolerates it)."
  [v spec window-a page-a]
  (let [window @window-a
        spec? (satisfies? protocol/itera-spec-plot v)
        page? (and spec? (satisfies? protocol/itera-page-plot v))]
    (if page?
      [:div {:style {:display "flex"
                     :flex-direction "column"
                     :gap "0.35rem"}}
       (container/container
        window-a
        (protocol/to-formatted-paged-hiccup v spec window @page-a))
       [:div {:style {:max-width (str (:width window) "px")}}
        (protocol/page-editor v spec window page-a)]]
      (container/container
       window-a
       (if spec?
         (protocol/to-formatted-hiccup v spec window)
         (converter/type->hiccup v))))))
