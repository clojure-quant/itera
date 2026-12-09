(ns itera.notebook-test
  (:require
   [clojure.java.io :as io]
   [clojure.string :as str]
   [clojure.test :refer [deftest is testing]]
   [itera.notebook :as nb]))

(defn- temp-dir []
  (str (java.nio.file.Files/createTempDirectory
        "itera-notebook-test"
        (make-array java.nio.file.attribute.FileAttribute 0))))

(defn- cleanup-dir! [dir]
  (doseq [f (reverse (file-seq (io/file dir)))]
    (io/delete-file f true)))

(deftest code-macro-returns-body-value-test
  (testing "outside a notebook run `code` is plain do"
    (is (nil? nb/*code-displays*))
    (is (= 3 (nb/code 1 2 3))))
  (testing "inside a run the body is registered but the value passes through"
    (let [displays (atom [])]
      (is (= 3 (binding [nb/*code-displays* displays]
                 (nb/code (+ 1 2)))))
      (is (= 1 (count @displays))))))

(deftest plot-macro-test
  (testing "a valid name wraps the value"
    (let [r (nb/plot "plot-1" (+ 1 2))]
      (is (= "plot-1" (:plot-name r)))
      (is (= 3 (:value r)))))
  (testing "an invalid name is rejected"
    (is (thrown-with-msg? clojure.lang.ExceptionInfo
                          #"Invalid notebook plot name"
                          (nb/plot "not a name" 1)))))

(deftest parse-markdown-and-code-test
  (let [text (str ";;; # Title\n"
                  ";;; second line\n"
                  "\n"
                  "(ns demo.parse)\n"
                  ";; an ordinary comment\n"
                  "(def a 1)\n"
                  "(def b\n"
                  "  ;; inner\n"
                  "  2)\n")
        segments (nb/parse-notebook-text text)]
    (is (= [:markdown :code :code :code] (mapv :type segments)))
    (testing "consecutive ;;; lines merge into one markdown segment"
      (is (= "# Title\nsecond line" (:markdown (first segments)))))
    (testing "ordinary comments are not rendered"
      (is (= "(ns demo.parse)" (:code (nth segments 1))))
      (is (= "(def a 1)" (:code (nth segments 2)))))))

(deftest parse-comment-inside-form-stays-code-test
  (let [segments (nb/parse-notebook-text "(def b\n  ;;; not markdown\n  2)\n")]
    (is (= [:code] (mapv :type segments)))
    (is (str/includes? (:code (first segments)) ";;; not markdown"))))

(deftest parse-trailing-markdown-test
  (let [segments (nb/parse-notebook-text "(def a 1)\n;;; trailing\n")]
    (is (= [:code :markdown] (mapv :type segments)))
    (is (= "trailing" (:markdown (second segments))))))

(deftest parse-reader-error-test
  (let [segments (nb/parse-notebook-text "(def a 1)\n(unbalanced")]
    (is (= [:code :error] (mapv :type segments)))
    (is (string? (:message (second segments))))))

(deftest discover-fixture-test
  (let [names (mapv :notebook/name (nb/available-notebooks))]
    (is (some #{"itera.notebook-fixture.inb"} names))
    (let [n (nb/find-notebook "itera.notebook-fixture.inb")]
      (is (= "itera.notebook-fixture" (:notebook/ns n)))
      (is (= "itera/notebook-fixture/inb.clj" (:notebook/path n)))
      (is (true? (:notebook/writable? n))))))

(deftest eval-notebook-streams-results-test
  (let [results (nb/eval-notebook "itera.notebook-fixture.inb")]
    (try
      (is (= :done (:status @results)))
      (let [cells (:cells @results)]
        (testing "the ns form and defs evaluated sequentially"
          (is (some #(= 42 (:value %)) cells)))
        (testing "code registered through the code macro is captured"
          (is (some #(seq (:code-displays %)) cells)))
        (testing "a failing form is recorded and evaluation continues"
          (let [err (some #(when (:ex %) %) cells)]
            (is (some? err))
            (is (= "fixture boom" (ex-message (:ex err))))))
        (testing "stdout of later forms is captured"
          (is (some #(str/includes? (str (:out %)) "after the error") cells))))
      (finally
        (when (find-ns 'itera.notebook-fixture)
          (remove-ns 'itera.notebook-fixture))))))

(deftest format-read-write-test
  (let [dir (temp-dir)
        file (io/file dir "study" "inb.clj")
        nb {:notebook/name "study.inb"
            :notebook/ns "study"
            :notebook/path "study/inb.clj"
            :notebook/file file
            :notebook/writable? true}]
    (try
      (do (io/make-parents file) (spit file "(ns study)"))
      (testing "format EDN sits beside inb.clj, named <plot>.edn"
        (is (= (io/file dir "study" "plot1.edn") (nb/format-path nb "plot1")))
        (is (= "study/plot1.edn" (nb/format-resource-path nb "plot1")))
        (is (= "demo/study1/plot1.edn"
               (nb/format-resource-path {:notebook/path "demo/study1/inb.clj"}
                                        "plot1"))))
      (testing "missing format reports :missing"
        (is (= :missing (:source (nb/read-format nb "plot1")))))
      (testing "write then read round-trips EDN"
        (is (:ok? (nb/write-format! nb "plot1" {:mark {:type "bar"}})))
        (is (= {:spec {:mark {:type "bar"}} :source :file}
               (nb/read-format nb "plot1"))))
      (testing "invalid EDN is reported instead of throwing"
        (spit (nb/format-path nb "plot1") "{:oops")
        (is (= :error (:source (nb/read-format nb "plot1"))))
        (is (string? (:error (nb/read-format nb "plot1")))))
      (testing "a read-only notebook cannot write"
        (is (false? (:ok? (nb/write-format! (assoc nb :notebook/writable? false)
                                            "plot1" {})))))
      (finally
        (cleanup-dir! dir)))))

(deftest set-cell-spec-persists-named-plot-test
  (let [dir (temp-dir)
        file (io/file dir "study" "inb.clj")
        nb {:notebook/name "study.inb"
            :notebook/ns "study"
            :notebook/path "study/inb.clj"
            :notebook/file file
            :notebook/writable? true}
        results (atom {:cells [{:index 0 :type :code :plot? true
                                :plot-name "plot1" :spec {:old true}}]} )]
    (try
      (do (io/make-parents file) (spit file "(ns study)"))
      (nb/set-cell-spec! nb results 0 {:new true})
      (is (= {:new true} (get-in @results [:cells 0 :spec])))
      (is (= :file (get-in @results [:cells 0 :spec-source])))
      (is (= {:new true} (:spec (nb/read-format nb "plot1"))))
      (finally
        (cleanup-dir! dir)))))
