;; Writes main.ys as Clojure with each statement on its own line of main.ys,
;; so that ys -C runs it and its errors name the student's lines.
;;
;; ys compiles YS to Clojure and keeps no lines. So this puts a marker,
;; "=>: worlds-at(N)", above each line that starts a statement, compiles the
;; file, and keeps the marker if the Clojure puts it in a body and the program
;; is otherwise the same. A marker that can't stay in front of its line is
;; tried again around it, as "do:" with the marker and the statement inside.
;; The kept markers give each statement's form its line, and the forms are
;; printed with new lines added so that each one starts on its own line.
;;
;; Each pass named after the output file is a file in bin, such as
;; bin/lines.clj, that adds itself to passes. A pass rewrites the forms and
;; names the files of definitions it needs at run time. They go on line 1,
;; which holds "!YS-v0" in main.ys.
;;
;; Usage: ys -C bin/layout.clj <bin folder> <main.ys> <main.clj> [<pass>...]
;; It writes nothing and exits with 1 if main.ys can't be laid out.

(def passes (atom []))

(defn register-pass! [pass] (swap! passes conj pass))

(def marker 'worlds-at)

(defn marker? [form] (and (seq? form) (= marker (first form))))

(defn compile-ys [text]
  (try (ys.ys/compile text) (catch Exception _ nil)))

(defn forms-of [clj]
  (try (clojure.core/read-string (str "[" clj "\n]")) (catch Exception _ nil)))

;; Finding the lines that start a statement

(defn indent [line] (count (re-find #"^ *" line)))

(defn in-block-scalar
  "For each line, whether it is the text of a block scalar, which is not code."
  [lines]
  (loop [[line & more] lines start nil acc []]
    (if (nil? line)
      acc
      (let [inside (and start (or (str/blank? line) (> (indent line) start)))
            start (if inside start (when (re-find #"(?:^|\s)[|>][-+0-9]*\s*(?:#.*)?$" line) (indent line)))]
        (recur more start (conj acc (boolean inside)))))))

(defn candidates
  "The indexes of the lines that look like the start of a pair. The library's
  load line is left out, so the first line event comes after the library has
  connected."
  [lines]
  (let [blocks (in-block-scalar lines)]
    (keep-indexed
     (fn [i line]
       (when (and (not (nth blocks i))
                  (re-find #"^\s*[^\s#!-][^#]*:(\s|$)" line)
                  (not (re-find #"^load\s*:" line)))
         i))
     lines)))

(defn block-end
  "The index after the last line of the statement that starts at index i."
  [lines i]
  (let [own (indent (nth lines i))]
    (loop [j (inc i)]
      (if (and (< j (count lines))
               (let [line (nth lines j)] (or (str/blank? line) (> (indent line) own))))
        (recur (inc j))
        j))))

(defn with-markers
  "main.ys with a marker for each chosen line. chosen maps a line's index to
  :before, for a marker above it, or :around, for do: around it."
  [lines chosen]
  (let [shift (fn [j] (* 2 (count (filter (fn [[i how]] (and (= how :around) (<= i j) (< j (block-end lines i)))) chosen))))
        spaces (fn [n] (apply str (repeat n " ")))]
    (str/join
     "\n"
     (mapcat
      (fn [j line]
        (let [moved (str (spaces (shift j)) line)
              at (str "=>: worlds-at(" (inc j) ")")]
          (case (chosen j)
            :before [(str (spaces (indent moved)) at) moved]
            :around (let [outer (- (indent moved) 2)]
                      [(str (spaces outer) "do:") (str (spaces (indent moved)) at) moved])
            [moved])))
      (range) lines))))

;; Checking where the markers landed

(defn body-start
  "The index where the body of a form starts, for the forms that have one."
  [form]
  (when (seq? form)
    (let [head (first form)
          after-params #(some->> form (keep-indexed (fn [i x] (when (vector? x) i))) first inc)]
      (cond
        (contains? '#{defn defn- fn} head) (after-params)
        (contains? '#{let each loop dotimes doseq when when-not when-let when-some for while binding} head) 2
        (= 'do head) 1
        :else nil))))

(defn markers-in-bodies?
  "Every marker is at the top level or in a body, with a form after it."
  [forms]
  (letfn [(check-seq [xs in-body?]
            (and (every? (fn [i]
                           (or (not (marker? (nth xs i)))
                               (and in-body?
                                    (< (inc i) (count xs))
                                    (not (marker? (nth xs (inc i)))))))
                         (range (count xs)))
                 (every? check (remove marker? xs))))
          (check [form]
            (cond
              (seq? form) (let [v (vec form)
                                b (min (or (body-start form) (count v)) (count v))]
                            (and (check-seq (subvec v 0 b) false) (check-seq (subvec v b) true)))
              (vector? form) (check-seq (vec form) false)
              (map? form) (every? check (mapcat identity form))
              :else true))]
    (check-seq (vec forms) true)))

(defn count-markers [form]
  (cond
    (marker? form) 1
    (or (seq? form) (vector? form)) (reduce + (map count-markers form))
    (map? form) (reduce + (map count-markers (mapcat identity form)))
    :else 0))

(defn expression?
  "Whether a form is a call or a special form, which (do form) can stand for.
  A catch clause or a function's arity list can't be wrapped."
  [form]
  (and (seq? form) (symbol? (first form)) (not (contains? '#{catch finally} (first form)))))

(defn normal
  "A form with the markers taken out, (do x) as x, and a let whose whole body
  is a let joined with it, so that two programs that differ only by markers
  compare equal. Each list and vector becomes a vector that starts with its
  kind, because a list and a vector with the same items are equal."
  [form]
  (letfn [(strip [form]
            (cond
              (seq? form)
              (let [form (apply list (map strip (remove marker? form)))]
                (cond
                  (and (= 'do (first form)) (= 2 (count form)) (expression? (second form))) (second form)
                  (and (= 'let (first form)) (= 3 (count form))
                       (seq? (nth form 2)) (= 'let (first (nth form 2))) (vector? (second (nth form 2))))
                  (let [inner (nth form 2)]
                    (apply list 'let (into (second form) (second inner)) (drop 2 inner)))
                  :else form))
              (vector? form) (mapv strip (remove marker? form))
              (map? form) (into {} (map (fn [[k v]] [(strip k) (strip v)]) form))
              :else form))
          (tag [form]
            (cond
              (seq? form) (into [:list] (map tag form))
              (vector? form) (into [:vector] (map tag form))
              (map? form) (into [:map] (map (fn [[k v]] [(tag k) (tag v)]) form))
              (set? form) (into [:set] (map tag form))
              :else [:atom (class form) form]))]
    (tag (strip form))))

(defn same-program? [original forms]
  (= (map normal original) (map normal (remove marker? forms))))

(defn choose-markers
  "Tries each candidate line in turn, keeping the markers that pass every check."
  [lines original]
  (reduce
   (fn [chosen i]
     (or (some (fn [how]
                 (let [trial (assoc chosen i how)
                       forms (some-> (compile-ys (with-markers lines trial)) forms-of)]
                   (when (and forms
                              (= (count trial) (count-markers forms))
                              (markers-in-bodies? forms)
                              (same-program? original forms))
                     trial)))
               [:before :around])
         chosen))
   {}
   (candidates lines)))

;; Giving each statement its line

(defn can-meta? [x] (or (seq? x) (vector? x) (map? x) (set? x) (symbol? x)))

(declare lift)

(defn with-line [form n]
  (if (can-meta? form)
    (vary-meta form assoc :ys-line n)
    (with-meta (list 'do form) {:ys-line n})))

(defn attach
  "Takes the markers out of a list of forms, and gives the form after each
  marker the marker's line."
  [xs]
  (loop [[x & more :as xs] xs pending nil acc []]
    (cond
      (empty? xs) acc
      (marker? x) (recur more (second x) acc)
      pending (recur more nil (conj acc (with-line (lift x) pending)))
      :else (recur more nil (conj acc (lift x))))))

(defn lift [form]
  (let [lifted (cond
                 (seq? form) (let [xs (attach form)]
                               ;; do: around a statement leaves (do x), which is x.
                               (if (and (= 'do (first xs)) (= 2 (count xs)) (:ys-line (meta (second xs))))
                                 (second xs)
                                 (apply list xs)))
                 (vector? form) (attach form)
                 (map? form) (into {} (map (fn [[k v]] [(lift k) (lift v)]) form))
                 :else form)]
    (if (and (can-meta? lifted) (meta form))
      (vary-meta lifted merge (meta form))
      lifted)))

;; Helpers for passes

(defn line-of [form] (:ys-line (meta form)))

(defn keep-meta
  "new with the metadata of old, which carries its line."
  [new old]
  (if (and (can-meta? new) (meta old))
    (vary-meta new merge (meta old))
    new))

(defn names
  "The names that a binding form (a symbol, or a vector or map that
  destructures) gives a value, leaving out _ names."
  [target]
  (cond
    (symbol? target) (if (or (= '& target) (str/starts-with? (name target) "_")) [] [target])
    (vector? target) (mapcat names (remove #{:as} target))
    (map? target) (mapcat (fn [[k v]]
                            (cond
                              (contains? #{:keys :syms :strs} k) (map (comp symbol name) v)
                              (= :as k) [v]
                              (= :or k) []
                              :else (names k)))
                          target)
    :else []))

;; Printing

(defn emit
  "Prints a form into out, an atom holding a vector of text, and starts a new
  line wherever a form has a line later than the current one."
  [out line form]
  (when-let [n (line-of form)]
    (when (> n @line)
      (swap! out conj (apply str (repeat (- n @line) "\n")))
      (reset! line n)))
  (let [items (fn [open close xs]
                (swap! out conj open)
                (doseq [[i x] (map-indexed vector xs)]
                  (when (pos? i) (swap! out conj " "))
                  (emit out line x))
                (swap! out conj close))]
    (cond
      (seq? form) (items "(" ")" form)
      (vector? form) (items "[" "]" form)
      (map? form) (items "{" "}" (mapcat identity form))
      (set? form) (items "#{" "}" form)
      :else (swap! out conj (pr-str form)))))

(defn lay-out [runtime forms]
  (let [out (atom [(str/join " " (map pr-str runtime))])
        line (atom 1)]
    (doseq [form forms]
      (swap! out conj " ")
      (emit out line form))
    (str (apply str @out) "\n")))

(defn read-file-forms [path]
  (clojure.core/read-string (str "[" (slurp path) "\n]")))

(defn main [[bin input output & pass-names]]
  (doseq [pass pass-names]
    (load-string (slurp (str bin "/" pass ".clj"))))
  (let [text (slurp input)
        lines (vec (str/split text #"\n" -1))
        original (some-> (compile-ys text) forms-of)]
    (when-not original (System/exit 1))
    (let [chosen (choose-markers lines original)
          forms (attach (forms-of (compile-ys (with-markers lines chosen))))
          forms (reduce (fn [forms pass] ((:rewrite pass) forms)) forms @passes)
          runtime (mapcat #(read-file-forms (str bin "/" %)) (distinct (mapcat :runtime @passes)))
          clj (lay-out runtime forms)]
      ;; The laid-out text must read back as the same number of forms.
      (when-not (= (+ (count runtime) (count forms)) (count (forms-of clj)))
        (System/exit 1))
      (spit output clj))))

(main ARGV)
