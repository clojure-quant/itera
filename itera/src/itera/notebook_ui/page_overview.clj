(ns itera.notebook-ui.page-overview
  "List the notebooks discovered on the classpath."
  (:require
   [hyper.core :as h]
   [itera.notebook :as notebook]))

(defn overview-page
  "Form-1 view listing every `inb.clj` notebook on the classpath."
  [_ctx]
  (fn [_req]
    (let [notebooks (notebook/available-notebooks)]
      [:div.page
       [:div {:style {:display "flex" :align-items "baseline" :gap "1rem"}}
        [:h1 "Notebooks"]
        [:a (merge {:style {:font-size "0.85rem" :font-weight "600"}}
                   (h/navigate :itera-model-list))
         "Models →"]]
       [:p {:style {:color "#64748b" :font-size "0.85rem"}}
        "Notebooks are classpath resources named "
        [:code "inb.clj"] " in a folder named after their namespace."]
       (if (seq notebooks)
         [:ul {:style {:list-style-type "none" :padding-left "0"}}
          (for [nb notebooks]
            [:li {:key (:notebook/name nb)
                  :style {:margin "0.35rem 0"}}
             [:a (merge {:style {:font-family "monospace"}}
                        (h/navigate :itera-notebook
                                    {:notebook-name (:notebook/name nb)}))
              (:notebook/name nb)]
             [:span {:style {:color "#94a3b8"
                              :font-size "0.75rem"
                              :margin-left "0.75rem"}}
              (:notebook/path nb)]])]
         [:div {:style {:color "#64748b"}} "No notebooks found."])])))
