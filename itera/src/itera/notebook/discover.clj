(ns itera.notebook.discover
  "Discover notebook files on the classpath.

   A notebook is a classpath resource named exactly `inb.clj` in a folder
   named after its namespace (the normal Clojure namespace-to-path logic).
   The notebook name is the resource path with `.clj` removed and `/`
   replaced by `.`:

     demo/study/ns/inb.clj  ->  demo.study.ns.inb  (ns demo.study.ns)

   A descriptor is a map:

     {:notebook/name       \"demo.study.ns.inb\"
      :notebook/ns         \"demo.study.ns\"
      :notebook/path       \"demo/study/ns/inb.clj\"
      :notebook/content    \"...source...\"
      :notebook/file       <java.io.File or nil>
      :notebook/writable?  true|false}

   `:notebook/file` is present only when the notebook is a plain file in a
   classpath directory (not packaged inside a jar), so plot format EDN files
   can be written in the same folder as the notebook."
  (:require
   [clojure.java.classpath :as classpath]
   [clojure.java.io :as io]
   [clojure.string :as str])
  (:import
   [java.io File]
   [java.util.jar JarEntry JarFile]))

(def notebook-filename "inb.clj")

(defn- notebook-path?
  "True when PATH (a classpath-relative resource path) names a notebook:
   a file called `inb.clj` inside a namespace folder."
  [path]
  (str/ends-with? path (str "/" notebook-filename)))

(defn- jar-notebook-paths []
  (mapcat
   (fn [^JarFile jar]
     (try
       (->> (.entries jar)
            enumeration-seq
            (filter (fn [^JarEntry e]
                      (and (not (.isDirectory e))
                           (notebook-path? (.getName e)))))
            (mapv (fn [^JarEntry e] (.getName e))))
       (finally
         (.close jar))))
   (classpath/classpath-jarfiles)))

(defn- directory-notebooks
  "Pairs of [relative-path file] for every notebook under a classpath
   directory."
  []
  (mapcat
   (fn [^File root]
     (let [root-path (.toPath root)]
       (->> (file-seq root)
            (filter #(.isFile ^File %))
            (map (fn [^File f]
                   [(-> (.relativize root-path (.toPath f))
                        (str)
                        (str/replace File/separator "/"))
                    f]))
            ;; notebook-path? also excludes a root-level inb.clj, which
            ;; has no namespace folder.
            (filter (fn [[path _]] (notebook-path? path))))))
   (classpath/classpath-directories)))

(defn- relative->name [path]
  (-> path
      (str/replace #"\.clj$" "")
      (str/replace "/" ".")))

(defn- name->ns [name]
  (str/replace name #"\.inb$" ""))

(defn- descriptor [path content file]
  (let [name (relative->name path)]
    {:notebook/name name
     :notebook/ns (name->ns name)
     :notebook/path path
     :notebook/content content
     :notebook/file file
     :notebook/writable? (boolean file)}))

(defn- read-path
  "Read the source of the notebook at classpath-relative PATH."
  [path]
  (try
    (slurp (io/resource path) :encoding "UTF-8")
    (catch Exception _
      ;; `io/resource` cannot resolve absolute file paths produced by some
      ;; classloaders; fall back to a direct read.
      (try
        (slurp (io/file path) :encoding "UTF-8")
        (catch Exception _ nil)))))

(defonce ^:private cache (atom nil))

(defn invalidate-cache!
  "Forget the discovered notebook list (the classpath is scanned again on the
   next `available-notebooks` call)."
  []
  (reset! cache nil))

(defn- scan-notebooks []
  (let [from-dirs (directory-notebooks)
        from-jars (map (fn [p] [p nil]) (jar-notebook-paths))
        by-path (reduce (fn [m [path file]] (assoc m path file))
                        {}
                        (concat from-dirs from-jars))]
    (->> by-path
         (map (fn [[path file]]
                ;; `path` is classpath-relative for directory entries; jar
                ;; entries use the same relative form.
                (descriptor path
                            (if file
                              (try (slurp file :encoding "UTF-8")
                                   (catch Exception _ (read-path path)))
                              (read-path path))
                            file)))
         (filter :notebook/content)
         (sort-by :notebook/name)
         vec)))

(defn available-notebooks
  "Every notebook on the classpath, sorted by notebook name.  Duplicate names
   (the same resource in more than one classpath root) are deduplicated, first
   occurrence winning.

   The result is cached for the process lifetime; notebook source is re-read on
   evaluation, so edits are picked up by `eval-notebook` without rescanning the
   classpath."
  []
  (or @cache (reset! cache (scan-notebooks))))

(defn find-notebook
  "Look up a notebook descriptor by name (`demo.study.ns.inb`) or by
   descriptor.  Returns nil when it is not on the classpath."
  [nb-or-name]
  (let [name (if (map? nb-or-name) (:notebook/name nb-or-name) nb-or-name)]
    (some #(when (= name (:notebook/name %)) %) (available-notebooks))))

(defn refresh
  "Re-read the notebook source from disk/classpath.  Falls back to the stored
   content when the resource cannot be read."
  [nb]
  (if-let [content (:notebook/file nb)]
    (assoc nb :notebook/content
           (try (slurp content :encoding "UTF-8")
                (catch Exception _ (:notebook/content nb))))
    nb))
