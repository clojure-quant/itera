(ns itera.notebook-ui.page-notebook
  "Notebook page: the interact-tab document without the option sidebar.

   The notebook is evaluated on mount in a future; results stream through a
   results atom that the page watches.  Re-run restarts the evaluation, and
   leaving the page cancels a run that is still going."
  (:require
   [hyper.core :as h]
   [itera.md :as md]
   [itera.notebook :as notebook]
   [itera.notebook-ui.cell :as cell]))

(defn- status-style [status]
  (case status
    :running {:color "#0f766e" :background "#ccfbf1"}
    :done    {:color "#15803d" :background "#dcfce7"}
    :error   {:color "#b91c1c" :background "#fee2e2"}
    :cancelled {:color "#92400e" :background "#fef3c7"}
    {:color "#475569" :background "#f1f5f9"}))

(defn- status-text [status]
  (case status
    :pending   "Queued"
    :running   "Running"
    :done      "Done"
    :error     "Error"
    :cancelled "Cancelled"
    "Unknown"))

(defn- format-calculated-at
  "Format the stored ISO instant in the server's local time zone."
  [s]
  (try
    (-> (java.time.Instant/parse (str s))
        (.atZone (java.time.ZoneId/systemDefault))
        (.format (java.time.format.DateTimeFormatter/ofPattern "yyyy-MM-dd HH:mm:ss")))
    (catch Throwable _ (str s))))

(defn- notebook-body [ctx nb results-a]
  (let [{:keys [cells status calculated-at cached?]} @results-a
        {:keys [popup-a code-a]} (cell/spec-cursors (:notebook/name nb))]
    [:div {:style {:position "fixed"
                   :inset "0"
                   :display "flex"
                   :flex-direction "column"
                   :overflow "hidden"
                   :box-sizing "border-box"
                   :background "#fff"}}
     [:div {:style {:flex "0 0 auto"
                    :display "flex"
                    :align-items "center"
                    :gap "0.5rem"
                    :padding "0.4rem 0.6rem"
                    :background "#f8fafc"
                    :border-bottom "1px solid #e2e8f0"
                    :box-sizing "border-box"}}
      [:a (merge {:style {:font-size "0.95rem"
                          :font-weight "600"
                          :line-height "1"
                          :padding "0.35rem 0.5rem"
                          :color "#334155"
                          :text-decoration "none"
                          :cursor "pointer"}
                  :title "Back to notebooks"
                  :aria-label "Back to notebooks"}
                 (h/navigate :itera-notebook-list))
       "↑"]
      [:span {:style {:font-weight "600"
                      :font-size "1rem"
                      :color "#0f172a"
                      :font-family "monospace"}}
       (:notebook/name nb)]
      [:span {:style (merge {:font-size "0.7rem"
                             :font-weight "600"
                             :border-radius "999px"
                             :padding "0.15rem 0.55rem"}
                            (status-style status))}
       (status-text status)]
      (when cached?
        [:span {:style {:font-size "0.7rem"
                        :font-weight "600"
                        :color "#0369a1"
                        :background "#e0f2fe"
                        :border-radius "999px"
                        :padding "0.15rem 0.55rem"}}
         "cached"])
      (when calculated-at
        [:span {:style {:font-size "0.75rem"
                        :color "#64748b"
                        :font-family "monospace"}}
         (str "Calculated " (format-calculated-at calculated-at))])
      [:span {:style {:flex "1"}}]
      [:button {:type "button"
                :style {:font-size "0.78rem"
                        :padding "0.25rem 0.7rem"
                        :border "1px solid #cbd5e1"
                        :background "#fff"
                        :border-radius "4px"
                        :cursor "pointer"
                        :color "#334155"}
                :data-on:click
                (h/action (notebook/eval-notebook-async ctx nb results-a))}
       "Re-run"]]
     [:div {:style {:flex "1"
                    :min-height "0"
                    :overflow-y "auto"
                    :box-sizing "border-box"}}
      (first md/head)
      (if (seq cells)
        (for [c cells]
          (cell/cell-view (:notebook/name nb) results-a popup-a code-a c))
        [:div {:style {:padding "1rem" :color "#64748b"}} "This notebook is empty."])]
     (cell/spec-popup nb results-a popup-a code-a)]))

(defn notebook-page
  "Route handler.  Resolves `:notebook-name` from the route and, on mount,
   loads the cached results or evaluates the notebook."
  [ctx]
  (fn [req]
    (let [notebook-name (get-in req [:hyper/route :path-params :notebook-name])
          nb (notebook/find-notebook notebook-name)]
      (h/view
       {:mount (fn []
                 (when nb
                   (let [results-a (atom nil)]
                     (if-let [cached (notebook/load-cached-results ctx nb)]
                       (reset! results-a cached)
                       (notebook/eval-notebook-async ctx nb results-a))
                     (h/watch! results-a)
                     {:results-a results-a})))
        :render (fn [r _req]
                  (if (or (nil? nb) (nil? r))
                    [:div.page
                     [:h1 "Notebook not found"]
                     [:p {:style {:font-family "monospace"}} notebook-name]
                     [:a (merge {:style {:font-weight "600"}}
                                (h/navigate :itera-notebook-list))
                      "← Notebooks"]]
                    (notebook-body ctx nb (:results-a r))))
        :unmount (fn [r]
                   (when r
                     (notebook/cancel-notebook! (:results-a r))))}))))
