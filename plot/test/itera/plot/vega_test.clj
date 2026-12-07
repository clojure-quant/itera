(ns itera.plot.vega-test
  (:require
   [clojure.test :refer [deftest is testing]]
   [itera.plot.vega :as vega]
   [itera.value.protocol :as protocol]))

(def rows [{:x 1 :y 2} {:x 3 :y 4}])

(def datasets {:table rows})

(deftest record-shape-test
  (let [vl (vega/vegalite rows)
        v  (vega/vega rows)]
    (is (= rows (:data vl)))
    (is (= :vegalite (:mode vl)))
    (is (= rows (:data v)))
    (is (= :vega (:mode v)))))

(deftest default-spec-test
  (is (nil? (protocol/default-spec (vega/vegalite rows))))
  (is (nil? (protocol/default-spec (vega/vega nil)))))

(deftest embed-options-vegalite-rows-test
  (let [{:keys [spec embedOpts]} (#'vega/embed-options rows :vegalite nil nil)]
    (is (= {:values rows} (:data spec)))
    (is (= {} embedOpts))))

(deftest embed-options-datasets-test
  (testing "vegalite map data goes into the spec's :datasets"
    (let [{:keys [spec embedOpts]} (#'vega/embed-options datasets :vegalite nil nil)]
      (is (= datasets (:datasets spec)))
      (is (= {} embedOpts))))
  (testing "vega map data fills matching :data entries with :values"
    (let [chart-spec {:data [{:name "table" :url "/r/data/foo"}]}
          {:keys [spec embedOpts]} (#'vega/embed-options datasets :vega chart-spec nil)]
      (is (= [{:name "table" :values rows}] (:data spec)))
      (is (= {:mode "vega"} embedOpts)))))

(deftest embed-options-vega-mode-test
  (is (= {:mode "vega"}
         (:embedOpts (#'vega/embed-options nil :vega nil nil))))
  (is (= {} (:embedOpts (#'vega/embed-options nil :vegalite nil nil)))))

(deftest embed-options-window-test
  (let [{:keys [spec]} (#'vega/embed-options
                        nil :vegalite {:width 100 :height 100 :mark "line"}
                        {:width 600 :height 400})]
    (is (= 600 (:width spec)))
    (is (= 400 (:height spec)))
    (is (= "line" (:mark spec)))
    (is (= {:type "fit" :contains "padding"} (:autosize spec)))))

;; ---------------------------------------------------------------------------
;; concat compositions
;; ---------------------------------------------------------------------------

(defn- fitted-vconcat [heights window & [extra]]
  (:spec (#'vega/embed-options
          nil :vegalite
          (merge {:vconcat (mapv (fn [h] {:mark "line" :height h}) heights)} extra)
          window)))

(deftest embed-options-vconcat-test
  (testing "children span the window width and heights keep their ratio"
    (let [spec (fitted-vconcat [200 100] {:width 600 :height 400})
          [a b] (:vconcat spec)]
      (is (= 600 (:width a) (:width b)))
      (is (pos? (:height a)))
      (is (pos? (:height b)))
      (is (< (:height b) (:height a)))
      (is (< 1.8 (/ (:height a) (:height b)) 2.2))
      (testing "the composition fits the window: spacing 20 and padding 10"
        (is (<= (+ (:height a) (:height b) 20 10) 400))
        (is (> (+ (:height a) (:height b) 20 10) 380)))))
  (testing "three children split proportionally"
    (let [spec (fitted-vconcat [100 100 200] {:width 800 :height 420})
          hs (mapv :height (:vconcat spec))]
      (testing "equal weights differ by at most one pixel"
        (is (<= (Math/abs (- (nth hs 0) (nth hs 1))) 1)))
      (is (< 1.8 (/ (last hs) (first hs)) 2.2))
      (is (<= (+ (reduce + hs) 40 10) 420))))
  (testing "the children share one data source and keep their encodings"
    (let [spec (fitted-vconcat [200 100] {:width 600 :height 400})]
      (is (= [:vconcat] (filterv #{:vconcat} (keys spec))))
      (is (= 2 (count (:vconcat spec))))))
  (testing "spacing and padding from the spec are honoured"
    (let [spec (fitted-vconcat [200 100] {:width 600 :height 400}
                               {:spacing 40 :padding 20})
          [a b] (:vconcat spec)]
      (is (<= (+ (:height a) (:height b) 40 40) 400))))
  (testing "a bound signal reserves a controls row"
    (let [plain (fitted-vconcat [200 100] {:width 600 :height 400})
          bound (fitted-vconcat [200 100] {:width 600 :height 400}
                                {:vconcat [{:mark "line" :height 200
                                            :params [{:name "a" :bind {:input "range"}}]}
                                           {:mark "bar" :height 100}]})]
      (is (< (reduce + (map :height (:vconcat bound)))
             (reduce + (map :height (:vconcat plain))))))))

(deftest embed-options-vconcat-flag-test
  (is (true? (:composition (#'vega/embed-options
                            nil :vegalite {:vconcat []} nil))))
  (is (nil? (:composition (#'vega/embed-options
                           nil :vegalite {:mark "line"} nil)))))

(deftest embed-options-hconcat-test
  (let [spec (:spec (#'vega/embed-options
                     nil :vegalite
                     {:hconcat [{:mark "line" :width 200}
                                {:mark "bar" :width 100}]}
                     {:width 600 :height 400}))
        [a b] (:hconcat spec)]
    (is (= 400 (:height a) (:height b)))
    (is (< (:width b) (:width a)))
    (is (< 1.8 (/ (:width a) (:width b)) 2.2))
    (is (<= (+ (:width a) (:width b) 20 10) 600))))

(deftest embed-options-nested-concat-test
  (let [spec (:spec (#'vega/embed-options
                     nil :vegalite
                     {:vconcat [{:hconcat [{:mark "line" :width 100}
                                           {:mark "bar" :width 100}]
                                 :height 200}
                                {:mark "bar" :height 100}]}
                     {:width 600 :height 400}))
        [top bottom] (:vconcat spec)
        [left right] (:hconcat top)]
    (is (< (:height bottom) (:height top)))
    (is (= 600 (:width top)))
    (is (= (:height top) (:height left) (:height right)))
    (is (< (:width left) 600))
    (is (<= (+ (:width left) (:width right) 20 10) 600))))

(deftest embed-options-concat-grid-left-alone-test
  (testing "a multi-column concat grid is not fitted"
    (let [grid {:concat [{:mark "line" :height 100} {:mark "bar" :height 100}
                         {:mark "point" :height 100} {:mark "area" :height 100}]
                :columns 2}
          spec (:spec (#'vega/embed-options nil :vegalite grid
                                            {:width 600 :height 400}))]
      (is (= (select-keys grid [:concat :columns])
             (select-keys spec [:concat :columns]))))))

(deftest embed-options-composition-no-window-test
  (testing "no window leaves a composition untouched"
    (let [grid {:vconcat [{:mark "line" :height 200} {:mark "bar" :height 100}]}]
      (is (= grid (:spec (#'vega/embed-options nil :vegalite grid nil)))))))

(deftest embed-options-nil-spec-test
  (is (= {} (:spec (#'vega/embed-options nil :vegalite nil nil))))
  (is (= {} (:spec (#'vega/embed-options rows :vega {} nil)))))

(deftest embed-options-window-autosize-test
  (let [window {:width 600 :height 400}
        spec-with (fn [autosize]
                    (:spec (#'vega/embed-options
                            nil :vega (cond-> {} (some? autosize) (assoc :autosize autosize))
                            window)))]
    (testing "default autosize becomes fit + contains padding"
      (is (= {:type "fit" :contains "padding"} (:autosize (spec-with nil)))))
    (testing "explicit pad becomes fit + contains padding"
      (is (= {:type "fit" :contains "padding"} (:autosize (spec-with "pad")))))
    (testing "fit becomes fit + contains padding"
      (is (= {:type "fit" :contains "padding"} (:autosize (spec-with "fit")))))
    (testing "fit-x keeps its axis and gains contains padding"
      (is (= {:type "fit-x" :contains "padding"} (:autosize (spec-with "fit-x")))))
    (testing "none is left alone"
      (is (= "none" (:autosize (spec-with "none")))))
    (testing "a map type keeps other keys"
      (is (= {:type "fit" :contains "padding" :resize true}
             (:autosize (spec-with {:type "fit" :resize true})))))
    (testing "a signal-valued autosize is left alone"
      (is (= {:signal "as"} (:autosize (spec-with {:signal "as"})))))))

(deftest embed-options-window-autosize-vegalite-test
  (let [window {:width 600 :height 400}
        spec-with (fn [autosize]
                    (:spec (#'vega/embed-options
                            nil :vegalite
                            (cond-> {} (some? autosize) (assoc :autosize autosize))
                            window)))]
    (testing "default autosize becomes fit + contains padding"
      (is (= {:type "fit" :contains "padding"} (:autosize (spec-with nil)))))
    (testing "explicit pad becomes fit + contains padding"
      (is (= {:type "fit" :contains "padding"} (:autosize (spec-with "pad")))))
    (testing "fit becomes fit + contains padding"
      (is (= {:type "fit" :contains "padding"} (:autosize (spec-with "fit")))))
    (testing "fit-x keeps its axis and gains contains padding"
      (is (= {:type "fit-x" :contains "padding"} (:autosize (spec-with "fit-x")))))
    (testing "none is left alone"
      (is (= "none" (:autosize (spec-with "none")))))
    (testing "a map type keeps other keys"
      (is (= {:type "fit" :contains "padding" :resize true}
             (:autosize (spec-with {:type "fit" :resize true})))))
    (testing "a signal-valued autosize is left alone"
      (is (= {:signal "as"} (:autosize (spec-with {:signal "as"})))))
    (testing "no window leaves the spec untouched"
      (is (= {} (:spec (#'vega/embed-options nil :vegalite {} nil)))))))

(deftest embed-options-window-autosize-scope-test
  (testing "no window leaves the spec untouched"
    (is (= {} (:spec (#'vega/embed-options nil :vega {} nil)))))
  (testing "vega-lite is also given the fitted autosize"
    (is (= {:type "fit" :contains "padding"}
           (:autosize (:spec (#'vega/embed-options
                              nil :vegalite {:width 100 :height 100}
                              {:width 600 :height 400})))))))

(deftest embed-options-vega-rows-untouched-test
  (let [{:keys [spec embedOpts]} (#'vega/embed-options rows :vega nil nil)]
    (is (not (contains? spec :data)))
    (is (= {:mode "vega"} embedOpts))))

(deftest fitted-plot-height-test
  (is (= 340 (#'vega/fitted-plot-height 400 60)))
  (is (nil? (#'vega/fitted-plot-height 400 nil)))
  (is (nil? (#'vega/fitted-plot-height nil 60)))
  (is (nil? (#'vega/fitted-plot-height 400 0)))
  (is (= 1 (#'vega/fitted-plot-height 400 500)))
  (is (nil? (#'vega/fitted-plot-height "400" 60)))
  (is (nil? (#'vega/fitted-plot-height 400 "60"))))

(deftest to-formatted-hiccup-test
  (is (some? (protocol/to-formatted-hiccup
              (vega/vegalite rows)
              {:mark "point" :encoding {:x {:field "x"}}}
              {:width 600 :height 400})))
  (is (some? (protocol/to-formatted-hiccup
              (vega/vega nil)
              {:$schema "https://vega.github.io/schema/vega/v5.json"
               :width 100 :height 100 :data [] :marks []}
              {:width 600 :height 400}))))

(deftest to-hiccup-test
  (is (some? (protocol/to-hiccup (vega/vegalite rows))))
  (is (some? (protocol/to-hiccup (vega/vega nil)))))