# itera [![Clojars: itera](https://img.shields.io/clojars/v/io.github.clojure-quant/itera.svg?label=itera)](https://clojars.org/io.github.clojure-quant/itera) [![Clojars: itera-plot](https://img.shields.io/clojars/v/io.github.clojure-quant/itera-plot.svg?label=itera-plot)](https://clojars.org/io.github.clojure-quant/itera-plot) [![Clojars: itera-pixi-timeseries](https://img.shields.io/clojars/v/io.github.clojure-quant/itera-pixi-timeseries.svg?label=itera-pixi-timeseries)](https://clojars.org/io.github.clojure-quant/itera-pixi-timeseries)
https://github.com/clojure-quant/quanta-studio/blob/main/dev-plot/src/quanta/studio/dev/page/viewer/backtest.cljs

"A modern Excel Sheet in the Browser. Self Hosted."

- Like in excel, you have cells into which you can enter values or formulas.
  - unlike excel this cells are not organized in a table, but in a graph editor.
- the types in each cell can be complex. So the value cells have special
  (extensible) editors. 
  - The option-ui editor allows to create the structure of a map
    which can hold multiple keys, which can have different types
  - The edn editor allows you to define arbitrary edn structure.
- the inter(ative) view shows input-ui on the left (the one you
  defined when you built the graph) and a document of all cells that
  you want to see.
- cells can be rendered with custom ui functions. 
  - table (which ui to define columns and its formats)
  - timeseries-ui (a special timeseries plot function)
  - vega/vegalite
- the entire graph calculates lazy on demand. 
  changing inputs, causes rerenders. good for data exploration
  or as a data pipeline playground.


## Notebooks

A notebook is a namespace stored as a classpath resource named `inb.clj`
in a folder named after the namespace (e.g. `demo/study/ns/inb.clj` for
`demo.study.ns`). Open `/itera/notebook` to list every discovered notebook;
the demo ships with:

- `/itera/notebook/demo.study.ns.inb`
- `/itera/notebook/demo.showcase.basics.inb`
- `/itera/notebook/demo.showcase.charts.inb`
- `/itera/notebook/demo.showcase.tables.inb`
- `/itera/notebook/demo.long-running-calc.inb` (sleeps 30 seconds the first time)

Each top-level form is evaluated sequentially in the notebook's namespace.
`;;;` comment lines are rendered as Markdown, and values that are plots become
part of the document. The notebook UI is the interact view without the option
sidebar.

```clojure
(ns demo.study.ns
  (:require [itera.notebook :refer [code plot]]
            [itera.plot.vega :refer [vegalite]]))

;;; ## A study

(code
 (def rows [{:x 1 :y 2} {:x 2 :y 5}]))

(plot "plot1" (vegalite rows))
```

`itera.notebook/code` shows its body as a highlighted code block and then
evaluates it (returning the body value). `itera.notebook/plot` names a plot;
its editable format is read from and written to `<plot-name>.edn` in the
same folder as the notebook (`demo/study/ns/plot1.edn` in the example
above).

From the REPL, `(itera.notebook/eval-notebook nb)` evaluates a notebook and
returns the results atom.

### Result cache

When an evaluation completes, the results are persisted with Nippy as
`<notebook-name>.nippy.gz`. The directory comes from the application context:

```clojure
{:itera/model-path "../models"
 :notebook-store   "/tmp/itera-notebook-store"} ; default when absent
```

Opening a notebook with a cache file shows the stored document immediately and
the header displays when it was calculated. **Re-run** evaluates again and
refreshes the cache. Plot format edits are re-read from their EDN files when a
cached notebook is opened.

## Run the Demo

clone this repo
```
cd demo
clj -X:itera
```
open browser on localhost:5000/itera

