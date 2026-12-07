(ns itera.plot.vega
  "Vega-Lite and Vega viewers via vega-embed, as a Hyper client component.

   The public fns take only the chart `data`:

     (vegalite rows)    ; Vega-Lite chart
     (vega datasets)    ; raw Vega chart

   The records store only the data and the mode (`:vega` or `:vegalite`).
   The editable chart spec is supplied only through
   itera.value.protocol/itera-spec-plot (the model node `:spec`); there is no
   construction-time default spec, so a bare value renders an empty chart.

   The spec is the Vega / Vega-Lite chart spec.  When rendered through
   itera-spec-plot the container `window` {:width <px> :height <px>} is merged
   into the spec's `:width`/`:height` (vega owns its size in the spec, so the
   fixed interact window overrides any `:width`/`:height` set in the spec) and
   the host element is sized from it.  Since Vega's and Vega-Lite's
   `width`/`height` are the plot rectangle, the default `pad` autosize grows
   the canvas around that rectangle -- past the fixed cell.  When a window is
   supplied the `autosize` of both modes is therefore normalized to `fit` with
   `:contains` padding, so the axes and padding fit inside the cell instead of
   being clipped.

   A concat composition (`:vconcat`, `:hconcat`) has no top-level
   width/height - Vega-Lite sizes each child separately - so the window is
   distributed over the children instead: every child spans the window width,
   and the heights are split in proportion to the heights the spec declares
   (a 200/100 spec in a 400 px cell gives roughly 247/123 after the spacing and
   padding are subtracted).  Nested compositions are fitted with the box their
   parent assigns them.

   Bound signal controls (`bind`) are rendered by Vega as an HTML form
   (`.vega-bindings`) below the plot rectangle, outside the area autosize
   accounts for.  After the embed resolves, the component measures the form
   and shrinks the view height so that bindings band fits inside the fixed
   cell instead of overflowing it.  A composition has no top-level height to
   shrink, so its fitting reserves one row per bound signal up front instead.

   Data attachment:
     - a map name -> raw value is injected into a raw Vega spec's matching
       `:data` entries as `:values` (the entry's `:url` is removed, `:format`
       is kept so Vega still parses the value);
     - for `:vegalite` a map name -> rows becomes the spec's `:datasets`
       (the spec then references it with {:data {:name ...}});
     - sequential rows are attached as the spec's `:data.values` for
       `:vegalite` only; raw Vega data should be inline in the spec or a
       named-dataset map.

   Data may also come from the spec's own `:url` entries.  The client embed is
   given an HTTP loader with file access disabled, so the esm.sh vega-loader
   build fetches relative URLs such as `/data/x.json` over HTTP instead of
   trying to read them from the filesystem.

   `vegalite` renders a Vega-Lite spec; `vega` forces vega-embed's \"vega\" mode
   for a raw Vega spec.

   The returned `Vega` record implements both itera.value.protocol (renders the
   data with an empty spec) and itera.value.protocol (`:spec` as the editable
   spec)."
  (:require [hyper.core :as h]
            [itera.input.codemirror :as input-cm]
            [itera.plot.template :as template]
            [itera.value.protocol :as spec-plot]))

(def head
  [[:style
    ".vega-embed canvas { display: block; }
     .vega-bindings { margin: 0; padding: 4px 0; display: flex; flex-wrap: wrap; gap: .5rem 1rem; font: 12px sans-serif; }
     .vega-bind { display: flex; align-items: center; gap: .35rem; }
     .vega-bind input[type=range] { width: 120px; }"]])

(defn- fitted-plot-height
  "Target canvas height that leaves `bindings-height` px of the window for the
   signal-binding form rendered below it.  nil when there is no box height or
   no non-zero bindings band (so the caller leaves the view alone).

   Pure reference rule for the fit applied by the embedded component; Hyper
   compiles each lifecycle segment on its own, so the component inlines the
   same arithmetic instead of calling this fn.  The component additionally
   subtracts the canvas/height-signal delta that autosize \"none\" specs add
   as vertical padding."
  [box-height bindings-height]
  (when (and (number? box-height) (pos? box-height)
             (number? bindings-height) (pos? bindings-height))
    (max 1 (- box-height bindings-height))))

(h/defc itera-vega-embed
  {:require [["https://esm.sh/vega-embed@6.26.0" :as vega-embed]
             ["https://esm.sh/vega-loader@4.5.4" :as vega-loader]]}
  [{:keys [options window]}]
  (render
   [:div {:style "width:100%;height:100%"}])
  (mount [root]
    (let [el (.querySelector root "div")
          loader (vega-loader/loader)
          embed-opts (.-embedOpts options)]
      (set! (.-fileAccess loader) false)
      (set! (.-loader embed-opts) loader)
      (-> ((.-default vega-embed) el (.-spec options) embed-opts)
          (.then (fn [res]
                   (set! (.-result ctx) res)
                   (let [spec (.-spec options)
                         autosize (:autosize spec)
                         autosize-type (if (map? autosize) (:type autosize) autosize)
                         composition? (.-composition options)
                         view (.-view res)
                         form (.querySelector root ".vega-bindings")
                         bh (when (and form (.querySelector form ".vega-bind"))
                              (.-offsetHeight form))
                         box (some-> window :height)
                         boxw (some-> window :width)
                         plot (when view (.querySelector root ".chart-wrapper canvas"))
                         ;; autosize "none" canvases also include the spec's
                         ;; vertical padding, which the height signal omits.
                         extra (when (and plot (= "none" autosize-type))
                                 (- (.-offsetHeight plot) (.height view)))]
                     ;; Vega renders the bound-signal controls below the plot
                     ;; rectangle; shrink the view so that band stays inside
                     ;; the fixed cell.  Mirrors fitted-plot-height.  A
                     ;; composition has no top-level height - its fitting
                     ;; reserved a row per binding instead.
                     (when (and view (not composition?) (number? box) (pos? box)
                                (number? bh) (pos? bh))
                       (.height view (max 1 (- (max 1 (- box bh)) (or extra 0))))
                       (.resize view)
                       (.runAsync view))
                     ;; A concat composition has no top-level size: the axes and
                     ;; padding of its children sit outside their plot rectangles,
                     ;; so the proportional split still overflows the cell.
                     ;; Measure the children's full bounds, subtract the
                     ;; overheads and re-run the layout (one pass converges).
                     (when (and view composition? (number? box) (pos? box)
                                (number? boxw) (pos? boxw))
                       ;; A concat composition has no top-level size: the axes
                       ;; and padding of its children sit outside their plot
                       ;; rectangles, and vega-embed reserves a band on the
                       ;; right for its actions menu.  Measure the canvas
                       ;; offset once, then scale the children to fit the
                       ;; embed's content box.
                       (let [vertical? (number? (.signal view "concat_0_height"))
                             children (if vertical? (:vconcat spec) (:hconcat spec))
                             n (if children (.-length children) 0)]
                         (when (pos? n)
                           (let [emb (.querySelector root ".vega-embed")
                                 cs (js/getComputedStyle emb)
                                 content-w (- (.-clientWidth emb)
                                              (js/parseFloat (.-paddingLeft cs))
                                              (js/parseFloat (.-paddingRight cs)))
                                 content-h (- (.-clientHeight emb)
                                              (js/parseFloat (.-paddingTop cs))
                                              (js/parseFloat (.-paddingBottom cs)))
                                 band (or bh 0)
                                 rb0 (.-bounds (.-root (.scenegraph view)))
                                 canvas0 (.querySelector root ".chart-wrapper canvas")
                                 delta-w (if canvas0
                                           (- (.-offsetWidth canvas0)
                                              (- (.-x2 rb0) (.-x1 rb0)))
                                           0)
                                 delta-h (if canvas0
                                           (- (.-offsetHeight canvas0)
                                              (- (.-y2 rb0) (.-y1 rb0)))
                                           0)
                                 target-w (max 1 (- content-w delta-w))
                                 target-h (max 1 (- content-h delta-h band))
                                 spacing (let [s (:spacing spec)]
                                           (if (number? s) s 20))]
                             (loop [iter 0]
                               (when (< iter 3)
                                 (let [root-item (.-root (.scenegraph view))
                                       rb (.-bounds root-item)
                                       sw (- (.-x2 rb) (.-x1 rb))
                                       sh (- (.-y2 rb) (.-y1 rb))]
                                   (when (or (> sw (+ target-w 2))
                                             (> sh (+ target-h 2)))
                                     (let [items (.-items root-item)
                                           frame (loop [i 0]
                                                   (when (< i (.-length items))
                                                     (let [it (aget items i)]
                                                       (if (= "frame" (.-role (.-mark it)))
                                                         it
                                                         (recur (inc i))))))
                                           rows (when frame (.-items frame))
                                           kids (array)]
                                       (when rows
                                         (loop [r 0]
                                           (when (< r (.-length rows))
                                             (let [its (.-items (aget rows r))]
                                               (loop [c 0]
                                                 (when (< c (.-length its))
                                                   (.push kids (aget its c))
                                                   (recur (inc c)))))
                                             (recur (inc r)))))
                                       (let [k (.-length kids)
                                             plot-w (.width view)
                                             plot-h (.height view)
                                             acc (loop [i 0
                                                        oh-h 0.0
                                                        oh-w 0.0
                                                        sum 0.0
                                                        ps (array)]
                                                   (if (< i k)
                                                     (let [b (.-bounds (aget kids i))
                                                           fh (- (.-y2 b) (.-y1 b))
                                                           fw (- (.-x2 b) (.-x1 b))
                                                           ph (if vertical?
                                                                (.signal view (str "concat_" i "_height"))
                                                                plot-h)
                                                           pw (if vertical?
                                                                plot-w
                                                                (.signal view (str "concat_" i "_width")))]
                                                       (aset ps i (if vertical? ph pw))
                                                       (recur (inc i)
                                                              (+ oh-h (- fh ph))
                                                              (js/Math.max oh-w (- fw pw))
                                                              (+ sum (if vertical? ph pw))
                                                              ps))
                                                     (array oh-h oh-w sum ps)))
                                             oh-h (aget acc 0)
                                             oh-w (aget acc 1)
                                             sum (aget acc 2)
                                             ps (aget acc 3)
                                             avail-h (- target-h oh-h (* spacing (dec k)))
                                             avail-w (- target-w oh-w)]
                                         (loop [i 0]
                                           (when (< i k)
                                             (let [p (aget ps i)
                                                   frac (if (pos? sum) (/ p sum) (/ 1.0 k))]
                                               (if vertical?
                                                 (.signal view (str "concat_" i "_height")
                                                          (js/Math.max 1 (js/Math.round (* avail-h frac))))
                                                 (.signal view (str "concat_" i "_width")
                                                          (js/Math.max 1 (js/Math.round (* avail-w frac))))))
                                             (recur (inc i))))
                                         (if vertical?
                                           (.width view (js/Math.max 1 (js/Math.round avail-w)))
                                           (.height view (js/Math.max 1 (js/Math.round avail-h))))
                                         (.run view)
                                         (recur (inc iter)))))))))))))))
          (.catch (fn [err] (js/console.error "vega-embed error" err))))))
  (update [root]
    (when-let [r (.-result ctx)]
      (let [v (.-view r)]
        (when v (.finalize v))))
    (set! (.-result ctx) nil)
    (let [el (.querySelector root "div")
          loader (vega-loader/loader)
          embed-opts (.-embedOpts options)]
      (set! (.-fileAccess loader) false)
      (set! (.-loader embed-opts) loader)
      (-> ((.-default vega-embed) el (.-spec options) embed-opts)
          (.then (fn [res]
                   (set! (.-result ctx) res)
                   (let [spec (.-spec options)
                         autosize (:autosize spec)
                         autosize-type (if (map? autosize) (:type autosize) autosize)
                         composition? (.-composition options)
                         view (.-view res)
                         form (.querySelector root ".vega-bindings")
                         bh (when (and form (.querySelector form ".vega-bind"))
                              (.-offsetHeight form))
                         box (some-> window :height)
                         boxw (some-> window :width)
                         plot (when view (.querySelector root ".chart-wrapper canvas"))
                         extra (when (and plot (= "none" autosize-type))
                                 (- (.-offsetHeight plot) (.height view)))]
                     (when (and view (not composition?) (number? box) (pos? box)
                                (number? bh) (pos? bh))
                       (.height view (max 1 (- (max 1 (- box bh)) (or extra 0))))
                       (.resize view)
                       (.runAsync view))
                     (when (and view composition? (number? box) (pos? box)
                                (number? boxw) (pos? boxw))
                       ;; A concat composition has no top-level size: the axes
                       ;; and padding of its children sit outside their plot
                       ;; rectangles, and vega-embed reserves a band on the
                       ;; right for its actions menu.  Measure the canvas
                       ;; offset once, then scale the children to fit the
                       ;; embed's content box.
                       (let [vertical? (number? (.signal view "concat_0_height"))
                             children (if vertical? (:vconcat spec) (:hconcat spec))
                             n (if children (.-length children) 0)]
                         (when (pos? n)
                           (let [emb (.querySelector root ".vega-embed")
                                 cs (js/getComputedStyle emb)
                                 content-w (- (.-clientWidth emb)
                                              (js/parseFloat (.-paddingLeft cs))
                                              (js/parseFloat (.-paddingRight cs)))
                                 content-h (- (.-clientHeight emb)
                                              (js/parseFloat (.-paddingTop cs))
                                              (js/parseFloat (.-paddingBottom cs)))
                                 band (or bh 0)
                                 rb0 (.-bounds (.-root (.scenegraph view)))
                                 canvas0 (.querySelector root ".chart-wrapper canvas")
                                 delta-w (if canvas0
                                           (- (.-offsetWidth canvas0)
                                              (- (.-x2 rb0) (.-x1 rb0)))
                                           0)
                                 delta-h (if canvas0
                                           (- (.-offsetHeight canvas0)
                                              (- (.-y2 rb0) (.-y1 rb0)))
                                           0)
                                 target-w (max 1 (- content-w delta-w))
                                 target-h (max 1 (- content-h delta-h band))
                                 spacing (let [s (:spacing spec)]
                                           (if (number? s) s 20))]
                             (loop [iter 0]
                               (when (< iter 3)
                                 (let [root-item (.-root (.scenegraph view))
                                       rb (.-bounds root-item)
                                       sw (- (.-x2 rb) (.-x1 rb))
                                       sh (- (.-y2 rb) (.-y1 rb))]
                                   (when (or (> sw (+ target-w 2))
                                             (> sh (+ target-h 2)))
                                     (let [items (.-items root-item)
                                           frame (loop [i 0]
                                                   (when (< i (.-length items))
                                                     (let [it (aget items i)]
                                                       (if (= "frame" (.-role (.-mark it)))
                                                         it
                                                         (recur (inc i))))))
                                           rows (when frame (.-items frame))
                                           kids (array)]
                                       (when rows
                                         (loop [r 0]
                                           (when (< r (.-length rows))
                                             (let [its (.-items (aget rows r))]
                                               (loop [c 0]
                                                 (when (< c (.-length its))
                                                   (.push kids (aget its c))
                                                   (recur (inc c)))))
                                             (recur (inc r)))))
                                       (let [k (.-length kids)
                                             plot-w (.width view)
                                             plot-h (.height view)
                                             acc (loop [i 0
                                                        oh-h 0.0
                                                        oh-w 0.0
                                                        sum 0.0
                                                        ps (array)]
                                                   (if (< i k)
                                                     (let [b (.-bounds (aget kids i))
                                                           fh (- (.-y2 b) (.-y1 b))
                                                           fw (- (.-x2 b) (.-x1 b))
                                                           ph (if vertical?
                                                                (.signal view (str "concat_" i "_height"))
                                                                plot-h)
                                                           pw (if vertical?
                                                                plot-w
                                                                (.signal view (str "concat_" i "_width")))]
                                                       (aset ps i (if vertical? ph pw))
                                                       (recur (inc i)
                                                              (+ oh-h (- fh ph))
                                                              (js/Math.max oh-w (- fw pw))
                                                              (+ sum (if vertical? ph pw))
                                                              ps))
                                                     (array oh-h oh-w sum ps)))
                                             oh-h (aget acc 0)
                                             oh-w (aget acc 1)
                                             sum (aget acc 2)
                                             ps (aget acc 3)
                                             avail-h (- target-h oh-h (* spacing (dec k)))
                                             avail-w (- target-w oh-w)]
                                         (loop [i 0]
                                           (when (< i k)
                                             (let [p (aget ps i)
                                                   frac (if (pos? sum) (/ p sum) (/ 1.0 k))]
                                               (if vertical?
                                                 (.signal view (str "concat_" i "_height")
                                                          (js/Math.max 1 (js/Math.round (* avail-h frac))))
                                                 (.signal view (str "concat_" i "_width")
                                                          (js/Math.max 1 (js/Math.round (* avail-w frac))))))
                                             (recur (inc i))))
                                         (if vertical?
                                           (.width view (js/Math.max 1 (js/Math.round avail-w)))
                                           (.height view (js/Math.max 1 (js/Math.round avail-h))))
                                         (.run view)
                                         (recur (inc iter)))))))))))))))
          (.catch (fn [err] (js/console.error "vega-embed error" err))))))
  (unmount [_]
    (when-let [r (.-result ctx)]
      (let [v (.-view r)]
        (when v (.finalize v))))))

(defn- inject-data
  "For raw Vega specs, replace :url with :values on each :data entry whose
   :name matches a key in DATA (a map of keyword -> raw value)."
  [spec data]
  (if (and (map? data) (sequential? (:data spec)))
    (update spec :data
            (fn [entries]
              (mapv (fn [entry]
                      (let [k (keyword (:name entry))]
                        (if (contains? data k)
                          (-> entry (dissoc :url) (assoc :values (get data k)))
                          entry)))
                    entries)))
    spec))

(defn- window-autosize
  "Vega and Vega-Lite `width`/`height` are the plot rectangle.  itera supplies
   the cell size as width/height, so fit the gutters inside that size instead
   of letting the default pad autosize grow the canvas past the cell.
   Signal-valued autosize and an explicit \"none\" are left alone."
  [autosize]
  (let [type (if (map? autosize) (:type autosize) autosize)
        type (or type "pad")]
    (cond
      (and (map? autosize) (:signal autosize)) autosize
      (= "none" type) autosize
      (#{"pad" "fit" "fit-x" "fit-y"} type)
      (-> (if (map? autosize) autosize {})
          (assoc :type (if (= "pad" type) "fit" type)
                 :contains "padding"))
      :else autosize)))

(defn- apply-window-autosize
  "When WINDOW supplies the cell size, normalize the spec's autosize so the
   axes and padding fit inside the cell instead of growing the canvas past it.
   Vega and Vega-Lite both treat width/height as the plot rectangle; their
   default \"pad\" autosize adds the gutters outside it.  Explicit \"none\" and
   signal-valued autosize are left alone (see `window-autosize`)."
  [spec window]
  (if (and window (:width window) (:height window))
    (assoc spec :autosize (window-autosize (:autosize spec)))
    spec))

;; ---------------------------------------------------------------------------
;; fitting a concat composition to the cell
;; ---------------------------------------------------------------------------

(def ^:private concat-keys [:vconcat :hconcat :concat])

(defn- concat-key
  "The concat composition keyword of SPEC, nil for unit, layer or facet specs."
  [spec]
  (when (map? spec)
    (some #(when (vector? (get spec %)) %) concat-keys)))

(defn- concat-direction
  "`:vertical`, `:horizontal`, or nil when the composition is not fitted.
   A `:concat` flows in rows of `:columns` children (all in one row by
   default); a grid with more than one row and more than one column is left
   alone."
  [spec kind]
  (case kind
    :vconcat :vertical
    :hconcat :horizontal
    :concat (let [n (count (:concat spec))
                  cols (:columns spec)]
              (cond
                (= 1 cols) :vertical
                (or (nil? cols) (>= (long cols) n)) :horizontal
                :else nil))))

(defn- concat-spacing
  "Gap between the children of a concat composition, in px."
  [spec]
  (let [s (or (:spacing spec) (get-in spec [:config :concat :spacing]) 20)]
    (if (number? s) (double s) 20.0)))

(defn- axis-padding
  "The vertical and horizontal space the composition needs around its
   children: [top+bottom, left+right]."
  [spec]
  (let [p (:padding spec)]
    (cond
      (number? p) [(* 2.0 (double p)) (* 2.0 (double p))]
      (map? p) [(+ (double (or (:top p) 5)) (double (or (:bottom p) 5)))
                (+ (double (or (:left p) 5)) (double (or (:right p) 5)))]
      :else [10.0 10.0])))

(defn- split-sizes
  "Split TOTAL into integer sizes proportional to WEIGHTS, at least 1 each and
   summing to TOTAL.  The last size absorbs the rounding remainder."
  [total weights]
  (let [n (count weights)]
    (if (zero? n)
      []
      (let [total (long (max n total))]
        (loop [ws weights
               left total
               out []]
          (if (= 1 (count ws))
            (conj out (max 1 left))
            (let [remaining (reduce + ws)
                  s (if (pos? remaining)
                      (max 1 (long (Math/round (* left (/ (double (first ws))
                                                          (double remaining))))))
                      1)]
              (recur (rest ws) (- left s) (conj out s)))))))))

(defn- bound-signal-count
  "Number of `:bind` entries in SPEC - one controls row each."
  [x]
  (cond
    (map? x) (+ (if (some? (:bind x)) 1 0)
                (reduce + 0 (map bound-signal-count (vals x))))
    (sequential? x) (reduce + 0 (map bound-signal-count x))
    :else 0))

(def ^:private binding-row-height
  "Height reserved per bound-signal control in a composition, px."
  24)

(defn- child-height
  "The height a concat child declares, falling back to the parent's or
   Vega-Lite's default of 200."
  [spec child]
  (double (or (:height child) (:height spec) 200)))

(defn- child-width
  [spec child]
  (double (or (:width child) (:width spec) 200)))

(declare fit-spec)

(defn- fit-concat
  "Scale the children of a concat composition to WINDOW.  Vertical: every child
   spans the window width and the heights are proportional to the declared
   heights.  Horizontal: every child spans the window height and the widths are
   proportional to the declared widths."
  [spec window direction]
  (let [kind (concat-key spec)
        children (get spec kind)
        n (count children)
        spacing (concat-spacing spec)
        band (* binding-row-height (bound-signal-count spec))
        [pad-v pad-h] (axis-padding spec)]
    (if (or (zero? n) (nil? direction))
      spec
      (if (= :vertical direction)
        (let [available (- (long (:height window))
                           (long (* spacing (dec n)))
                           (long pad-v)
                           (long band))
              sizes (split-sizes available (mapv #(child-height spec %) children))]
          (assoc spec kind
                 (mapv (fn [child h]
                         (fit-spec (assoc child :width (:width window) :height h)
                                   {:width (:width window) :height h}))
                       children sizes)))
        (let [available (- (long (:width window))
                           (long (* spacing (dec n)))
                           (long pad-h))
              child-h (max 1 (- (long (:height window)) (long band)))
              sizes (split-sizes available (mapv #(child-width spec %) children))]
          (assoc spec kind
                 (mapv (fn [child w]
                         (fit-spec (assoc child :width w :height child-h)
                                   {:width w :height child-h}))
                       children sizes)))))))

(defn- fit-spec
  "Apply the WINDOW box to SPEC.  A concat composition is scaled over its
   children (see `fit-concat`); a unit or layer spec gets the window as its
   width and height."
  [spec window]
  (if (and (map? spec) (:width window) (:height window))
    (if-let [kind (concat-key spec)]
      (fit-concat spec window (concat-direction spec kind))
      (assoc spec :width (:width window) :height (:height window)))
    spec))

(defn- embed-options
  "Build the itera-vega-embed `options` map from DATA, MODE, CHART-SPEC and
   WINDOW.  DATA is rows/datasets only; the chart spec comes from the caller."
  [data mode chart-spec window]
  (let [chart-spec (if (map? chart-spec) chart-spec {})
        composition? (some? (concat-key chart-spec))
        spec (fit-spec chart-spec window)
        base-embed (cond-> {}
                     (= mode :vega) (assoc :mode "vega"))
        spec (apply-window-autosize spec window)
        spec (if (= mode :vega) (inject-data spec data) spec)
        [spec embed-opts]
        (cond
          (and (= mode :vegalite) (map? data))
          [(assoc spec :datasets data) base-embed]

          (and (= mode :vegalite) (sequential? data))
          [(assoc spec :data {:values (vec data)}) base-embed]

          :else
          [spec base-embed])]
    (cond-> {:spec spec :embedOpts embed-opts}
      composition? (assoc :composition true))))

(defn- render
  "Build the itera-vega-embed element.  STYLE is derived from WINDOW only."
  [data mode chart-spec window]
  (let [style (some-> window spec-plot/window->style)]
    (itera-vega-embed
     (cond-> {:options (embed-options data mode chart-spec window)}
       window (assoc :window window)
       style  (assoc :style style)))))

(defrecord Vega [data mode]
  itera.value.protocol/itera-convertable
  (to-hiccup [_] (render data mode nil nil))
  spec-plot/itera-spec-plot
  (to-formatted-hiccup [_ spec window] (render data mode spec window))
  (default-spec [_] nil)
  (spec-editor [_ _spec code-a]
    (input-cm/codemirror-ui code-a {:style {:height "440px"}})))

(defn vegalite [data] (->Vega data :vegalite))
(defn vega     [data] (->Vega data :vega))

(defmethod template/templateable-plot :vega     [_] vegalite)
(defmethod template/templateable-plot :vegalite [_] vegalite)
(defmethod template/templateable-plot :vega-raw [_] vega)
