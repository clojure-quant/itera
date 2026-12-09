(ns itera.notebook-ui.cell
  "Render one notebook cell and the shared plot-format popup.

   The cell layout is the interact tab without the sidebar: `;;;` markdown,
   highlighted `code` blocks, stdout/errors, and plots in the same resizable
   containers as itera.model-ui.cell-ui."
  (:require
   [clojure.edn :as edn]
   [clojure.pprint :as pprint]
   [clojure.string :as str]
   [hyper.core :as h]
   [itera.md :as md]
   [itera.notebook :as notebook]
   [itera.notebook-ui.code :as code]
   [itera.value.protocol :as protocol]
   [itera.value.ui :as value-ui]))

(def default-window
  "Default plot window for notebook cells (px)."
  {:width 660 :height 420})

(def ^:private muted-style
  {:color "#64748b" :font-size "0.8rem"})

(defn- window-cursor [nb-name cell-index]
  (h/tab-cursor [:itera-notebook nb-name :window (str cell-index)]
                default-window))

(defn- page-cursor [nb-name cell-index v spec window]
  (h/tab-cursor [:itera-notebook nb-name :page (str cell-index)]
                (protocol/init-page v spec window)))

(defn spec-cursors
  "Cursors shared by every cell and the format popup."
  [nb-name]
  {:popup-a (h/tab-cursor [:itera-notebook nb-name :spec-popup] nil)
   :code-a (h/tab-cursor [:itera-notebook nb-name :spec-code] "")})

(defn- pprint-form [form]
  (binding [pprint/*print-right-margin* 80
            pprint/*print-miser-width* 70]
    (with-out-str (pprint/pprint form))))

(defn- code-displays [cell]
  (for [[group-index forms] (map-indexed vector (:code-displays cell))
        [form-index form] (map-indexed vector forms)]
    [:div {:key [group-index form-index]
           :style {:margin-bottom "0.5rem"}}
     (code/code-ui (pprint-form form))]))

(defn- error-block [cell]
  (let [message (or (:error-message cell)
                    (some-> (:ex cell) ex-message)
                    (some-> (:ex cell) str))]
    (when message
      [:div {:style {:color "#b91c1c"
                     :background "#fef2f2"
                     :border "1px solid #fecaca"
                     :border-radius "0.25rem"
                     :padding "0.4rem 0.6rem"
                     :margin-top "0.35rem"
                     :font-size "0.8rem"
                     :font-family "monospace"
                     :white-space "pre-wrap"}}
       message])))

(defn- stdout-block [cell]
  (let [out (:out cell)]
    (when-not (str/blank? out)
      [:pre {:style {:background "#f8fafc"
                     :border "1px solid #e2e8f0"
                     :border-radius "0.25rem"
                     :padding "0.4rem 0.6rem"
                     :margin "0.35rem 0 0"
                     :font-size "0.8rem"
                     :font-family "ui-monospace, SFMono-Regular, Menlo, monospace"
                     :white-space "pre-wrap"
                     :overflow "auto"}}
       out])))

(defn- spec-error-block [cell]
  (when-let [err (:spec-error cell)]
    [:div {:style (assoc muted-style :color "#b45309" :margin-top "0.25rem")}
     (str "Plot format error: " err)]))

(defn- plot-block [nb-name results-a popup-a code-a cell]
  (let [v (:value cell)
        spec (:spec cell)
        spec? (satisfies? protocol/itera-spec-plot v)
        cell-index (:index cell)
        window-a (window-cursor nb-name cell-index)
        window @window-a
        page? (and spec? (satisfies? protocol/itera-page-plot v))
        page-a (when page? (page-cursor nb-name cell-index v spec window))
        deps (cond-> [popup-a code-a window-a] page-a (conj page-a))]
    (h/reactive
     deps
     (let [spec (get-in @results-a [:cells cell-index :spec] spec)
           window @window-a
           page? (and spec? (satisfies? protocol/itera-page-plot v))
           page-a (or page-a
                      (when page? (page-cursor nb-name cell-index v spec window)))]
       [:div {:style {:margin-top "0.5rem"
                      :display "flex"
                      :flex-direction "column"
                      :gap "0.35rem"}}
        [:div {:style {:display "flex"
                       :align-items "center"
                       :gap "0.4rem"}}
         (when-let [plot-name (:plot-name cell)]
           [:span {:style {:font-size "0.75rem"
                           :font-weight "600"
                           :color "#334155"
                           :background "#f1f5f9"
                           :border-radius "999px"
                           :padding "0.1rem 0.5rem"}}
            plot-name])
         (when spec?
           [:button {:type "button"
                     :title "Edit plot format"
                     :aria-label "Edit plot format"
                     :style {:cursor "pointer"
                             :border "1px solid #cbd5e1"
                             :background "#f8fafc"
                             :border-radius "4px"
                             :padding "0.1rem 0.4rem"
                             :font-size "0.72rem"}
                     :data-on:click
                     (h/action
                      (reset! code-a
                              (with-out-str (pprint/pprint spec)))
                      (reset! popup-a cell-index))}
            "Edit format"])]
        (value-ui/plot-view v spec window-a page-a)]))))

(defn cell-view
  "Render one cell.

   A code cell shows its `;;;` counterpart, the code registered through
   `itera.notebook/code`, then stdout, errors and the plot (when the form value
   is a plot)."
  [nb-name results-a popup-a code-a cell]
  (let [index (:index cell)]
    [:div {:key index
           :style {:padding "0.85rem 1rem"
                   :border-bottom "1px solid #eef2f7"}}
     (case (:type cell)
       :markdown
       [:div {:style {:margin "0.15rem 0"}}
        (md/render (:markdown cell))]

       :error
       [:div {:style {:color "#b91c1c" :font-family "monospace" :font-size "0.8rem"}}
        (str "Reader error: " (:message cell))]

       :code
       [:div
        (when (seq (:code-displays cell))
          [:div {:style {:margin-bottom "0.5rem"}}
           (code-displays cell)])
        (stdout-block cell)
        (error-block cell)
        (spec-error-block cell)
        (when (and (:plot? cell) (some? (:value cell)))
          (plot-block nb-name results-a popup-a code-a cell))]

       nil)]))

(defn- save-spec! [nb results-a cell-index code-a popup-a]
  (try
    (let [spec (edn/read-string @code-a)
          result (notebook/set-cell-spec! nb results-a cell-index spec)]
      (when (:ok? result)
        (reset! popup-a nil)))
    (catch Throwable _ nil)))

(defn spec-popup
  "Modal format editor for the cell in `popup-a` (a cursor holding a cell
   index, or nil when closed)."
  [nb results-a popup-a code-a]
  (when-let [cell-index @popup-a]
    (let [cell (get-in @results-a [:cells cell-index])
          v (:value cell)
          spec (:spec cell)]
      [:div {:style {:position "fixed"
                     :inset "0"
                     :background "rgba(17,24,39,0.45)"
                     :z-index "1000"
                     :display "flex"
                     :align-items "center"
                     :justify-content "center"
                     :padding "1rem"}
             :data-on:click (h/action (reset! popup-a nil))}
       [:div {:style {:background "white"
                      :border-radius "0.5rem"
                      :box-shadow "0 10px 30px rgba(0,0,0,0.2)"
                      :width "min(820px,100%)"
                      :max-height "92vh"
                      :display "flex"
                      :flex-direction "column"
                      :gap "0.6rem"
                      :padding "0.85rem"}
              :data-on:click (h/expr (.stopPropagation evt))}
        [:div {:style {:font-weight "600" :font-size "0.85rem" :font-family "monospace"}}
         (str "Edit plot format"
              (when-let [plot-name (:plot-name cell)]
                (str " — " plot-name)))]
        (when-let [file (and (:plot-name cell) (notebook/format-path nb (:plot-name cell)))]
          [:div {:style (assoc muted-style :font-family "monospace")}
           (str "Saved to " (.getName file) " in the notebook's folder.")])
        (when v
          (protocol/spec-editor v spec code-a))
        [:div {:style {:display "flex" :justify-content "space-between" :gap "0.5rem"}}
         [:button {:type "button"
                   :style {:cursor "pointer"}
                   :data-on:click (h/action (reset! popup-a nil))}
          "Close"]
         [:button {:type "button"
                   :style {:cursor "pointer"}
                   :data-on:click
                   (h/action
                    (save-spec! nb results-a cell-index code-a popup-a))}
          "Save"]]]])))
