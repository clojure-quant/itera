(ns itera.notebook-store-test
  (:require
   [clojure.java.io :as io]
   [clojure.string :as str]
   [clojure.test :refer [deftest is testing]]
   [itera.notebook :as notebook]
   [itera.notebook.store :as store]
   [itera.value.protocol :as protocol]))

(defn- temp-dir []
  (str (java.nio.file.Files/createTempDirectory
        "itera-notebook-store-test"
        (make-array java.nio.file.attribute.FileAttribute 0))))

(defn- cleanup-dir! [dir]
  (doseq [f (reverse (file-seq (io/file dir)))]
    (io/delete-file f true)))

(defrecord FakePlot [data]
  protocol/itera-convertable
  (to-hiccup [_] [:span (str data)])
  protocol/itera-spec-plot
  (to-formatted-hiccup [_ spec _window] [:span (str data " " spec)])
  (default-spec [_] {:default true})
  (spec-editor [_ _spec _code-a] nil))

(defn- fake-nb
  ([name] (fake-nb name nil))
  ([name file]
   {:notebook/name name
    :notebook/ns "itera.store-test"
    :notebook/path (str (-> name (str/replace #"\.inb$" "") (str/replace "." "/"))
                          "/inb.clj")
    :notebook/content "(ns itera.store-test)"
    :notebook/file file
    :notebook/writable? (boolean file)}))

(deftest default-store-paths-test
  (testing "default directory"
    (is (= "/tmp/itera-notebook-store" store/default-dir))
    (is (= (io/file "/tmp/itera-notebook-store")
           (store/store-dir {}))))
  (testing "context override"
    (is (= (io/file "/tmp/custom-store")
           (store/store-dir {:notebook-store "/tmp/custom-store"}))))
  (testing "file naming uses <notebook-name>.nippy.gz"
    (is (= "demo.study.ns.inb.nippy.gz"
           (.getName (store/results-file {}
                                        (fake-nb "demo.study.ns.inb")))))))

(deftest save-load-roundtrip-test
  (let [dir (temp-dir)
        ctx {:notebook-store dir}
        nb (fake-nb "itera.roundtrip.inb")
        results {:status :done
                 :calculated-at "2026-12-06T10:11:12Z"
                 :cells [{:index 0 :type :markdown :markdown "# Hi"
                          :status :done}
                         {:index 1 :type :code :status :done
                          :code "(+ 1 2)" :value 3 :out "hello\n"}
                         {:index 2 :type :code :status :error
                          :ex (ex-info "boom" {})}
                         {:index 3 :type :code :status :done
                          :value (->FakePlot 7) :plot? true
                          :plot-name "p" :code-displays ['(+ 1 2)]}]
                 :run-id "old"
                 :current-run-id "old"}]
    (try
      (let [{:keys [ok? path]} (store/save-results! ctx nb results)
            file (io/file path)]
        (is ok?)
        (is (= "itera.roundtrip.inb.nippy.gz" (.getName file)))
        (testing "the file is gzip encoded"
          (with-open [in (io/input-stream file)]
            (is (= 0x1f (.read in)))
            (is (= 0x8b (.read in)))))
        (let [loaded (store/load-results ctx nb)]
          (is (map? loaded))
          (is (= :done (:status loaded)))
          (is (true? (:cached? loaded)))
          (is (= "itera.roundtrip.inb" (:notebook/name (:notebook loaded))))
          (is (= "2026-12-06T10:11:12Z" (:calculated-at loaded)))
          (is (nil? (:run-id loaded)))
          (testing "values round-trip, including records"
            (is (= 3 (get-in loaded [:cells 1 :value])))
            (is (= "hello\n" (get-in loaded [:cells 1 :out])))
            (is (= 7 (:data (get-in loaded [:cells 3 :value])))))
          (testing "failed plot? flag is recomputed from the record when loaded"
            (is (= {:default true}
                   (protocol/default-spec (get-in loaded [:cells 3 :value])))))
          (testing "exceptions become error messages"
            (is (nil? (get-in loaded [:cells 2 :ex])))
            (is (= "boom" (get-in loaded [:cells 2 :error-message])))
            (is (= "clojure.lang.ExceptionInfo"
                   (get-in loaded [:cells 2 :error-class]))))))
      (finally
        (cleanup-dir! dir)))))

(deftest unfreezable-values-are-dropped-test
  (let [dir (temp-dir)
        ctx {:notebook-store dir}
        nb (fake-nb "itera.unfreezable.inb")
        results {:status :done
                 :cells [{:index 0 :type :code :status :done
                          :value (fn [] 1) :plot? true}
                         {:index 1 :type :code :status :done
                          :value #'clojure.core/inc}
                         {:index 2 :type :code :status :done :value 42}]}]
    (try
      (is (:ok? (store/save-results! ctx nb results)))
      (let [loaded (store/load-results ctx nb)]
        (testing "a function value is omitted"
          (is (not (contains? (get-in loaded [:cells 0]) :value)))
          (is (true? (get-in loaded [:cells 0 :value-omitted?])))
          (is (false? (get-in loaded [:cells 0 :plot?]))))
        (testing "a Var value is omitted"
          (is (not (contains? (get-in loaded [:cells 1]) :value))))
        (testing "a plain serializable value is kept"
          (is (= 42 (get-in loaded [:cells 2 :value])))))
      (finally
        (cleanup-dir! dir)))))

(deftest corrupt-cache-returns-nil-test
  (let [dir (temp-dir)
        ctx {:notebook-store dir}
        nb (fake-nb "itera.corrupt.inb")
        file (store/results-file ctx nb)]
    (try
      (spit file "not nippy")
      (is (nil? (store/load-results ctx nb)))
      (finally
        (cleanup-dir! dir)))))

(deftest eval-notebook-persists-results-test
  (let [dir (temp-dir)
        ctx {:notebook-store dir}
        nb {:notebook/name "itera.eval-store.inb"
            :notebook/ns "itera.eval-store"
            :notebook/path "itera/eval-store/inb.clj"
            :notebook/content (str "(ns itera.eval-store)\n"
                                   "(* 6 7)\n")
            :notebook/file nil
            :notebook/writable? false}
        results (atom nil)]
    (try
      (notebook/eval-notebook ctx nb results)
      (is (= :done (:status @results)))
      (is (string? (:calculated-at @results)))
      (let [file (store/results-file ctx nb)
            loaded (notebook/load-cached-results ctx nb)]
        (is (.exists (io/file file)))
        (is (= 42 (get-in loaded [:cells 1 :value])))
        (is (true? (:cached? loaded)))
        (is (= (:calculated-at @results) (:calculated-at loaded))))
      (finally
        (when (find-ns 'itera.eval-store)
          (remove-ns 'itera.eval-store))
        (cleanup-dir! dir)))))

(deftest load-cached-results-refreshes-named-plot-format-test
  (let [dir (temp-dir)
        file (io/file dir "study" "inb.clj")
        ctx {:notebook-store dir}
        nb (fake-nb "study.inb" file)
        results {:status :done
                 :cells [{:index 0 :type :code :status :done
                          :value (->FakePlot 7) :plot? true
                          :plot-name "p" :spec {:old true}}]}]
    (try
      (do (io/make-parents file) (spit file "(ns study)"))
      (is (:ok? (notebook/write-format! nb "p" {:new true})))
      (is (:ok? (store/save-results! ctx nb results)))
      (let [loaded (notebook/load-cached-results ctx nb)]
        (is (= {:new true} (get-in loaded [:cells 0 :spec])))
        (is (= :file (get-in loaded [:cells 0 :spec-source]))))
      (finally
        (cleanup-dir! dir)))))