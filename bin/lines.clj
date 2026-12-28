;; The pass for programs.executed_lines, loaded by bin/layout.clj.
;; Before each statement that has a line, it puts a call that sends the line.
;; After each def and let binding, and on each turn of a loop, it puts a call
;; that sends the value. A function sends its parameters with its own line
;; when it is called. A statement that changes an atom with swap! or reset!
;; sends the atom after it.

(def lines-places (atom 0))

(declare lines-rewrite lines-item lines-change)

(defn lines-reports [n target]
  (for [local (names target)]
    (list 'worlds-var n (str local) local)))

(defn lines-bindings
  "A let's bindings, each followed by a binding that sends its value."
  [n pairs]
  (vec (mapcat (fn [[target value]]
                 (concat [target (lines-item value n)]
                         (mapcat (fn [report] ['worlds-ignored report]) (lines-reports n target))))
               (partition 2 pairs))))

(defn lines-body [forms n]
  (map #(lines-item % n) forms))

(defn lines-arity
  "A function's parameters arrive as changes on the function's own line."
  [n [params & body]]
  (let [given (lines-reports n params)]
    (if (and n (seq given))
      (list* params (concat [(list 'worlds-line n)] given (if (seq body) (lines-body body n) [nil])))
      (list* params (lines-body body n)))))

(defn lines-function [[head & more] n]
  (let [[before arities] (split-with #(not (or (vector? %) (seq? %))) more)]
    (if (vector? (first arities))
      (concat [head] before (lines-arity n arities))
      (concat [head] before (map #(keep-meta (lines-arity n %) %) arities)))))

(defn lines-loop
  "loop, each, dotimes, doseq and for: each turn sends the values it binds,
  against the loop's line, when they have changed."
  [[head bindings & body] n place]
  (let [pairs (partition 2 bindings)
        targets (map first (remove (comp keyword? first) pairs))
        reports (for [target targets local (names target)]
                  (list 'worlds-turn place n (str local) local))
        bindings (vec (mapcat (fn [[k v]] [k (lines-item v n)]) pairs))
        body (lines-body body n)]
    (cond
      (or (nil? n) (empty? reports)) (list* head bindings body)
      ;; for takes one expression.
      (= 'for head) (if (= 1 (count body))
                      (list head bindings (list* 'do (concat reports body)))
                      (list* head bindings body))
      :else (list* head bindings (concat reports body)))))

(def lines-loops '#{loop each dotimes doseq for})

(defn lines-rewrite [form n]
  (keep-meta
   (cond
     (seq? form)
     (let [head (first form)]
       (cond
         (contains? '#{quote var ns defmacro comment} head) form
         (contains? '#{defn defn- fn} head) (apply list (lines-function form n))
         (contains? '#{let when-let if-let when-some if-some} head)
         (list* head (lines-bindings n (second form)) (lines-body (drop 2 form) n))
         (contains? lines-loops head)
         (let [place (swap! lines-places inc)]
           (list 'do (list 'worlds-forget place) (lines-loop form n place)))
         :else (apply list (lines-body form n))))
     (vector? form) (mapv #(lines-item % n) form)
     (map? form) (into {} (map (fn [[k v]] [(lines-item k n) (lines-item v n)]) form))
     :else form)
   form))

(defn lines-statement
  "A form with a line: the line call, then the form, then what it changed.
  ys wraps the file's last statement in +++, which keeps its value."
  [form]
  (let [n (line-of form)
        head (when (seq? form) (first form))]
    (if (and (= '+++ head) (= 2 (count form)))
      (keep-meta (list '+++ (lines-statement (with-line (second form) n))) form)
      (lines-change form n head))))

(defn lines-change [form n head]
  (let [rewritten (lines-rewrite form n)
        line (list 'worlds-line n)
        wrap (fn [& forms] (with-meta (apply list 'do line forms) {:ys-line n}))]
    (cond
      (and (= 'def head) (symbol? (second form)) (= 3 (count form)))
      (wrap rewritten (list 'worlds-var n (str (second form)) (second form)))
      (= '+def head)
      (apply wrap rewritten (lines-reports n (second form)))
      (and (contains? '#{swap! reset! swap-vals! reset-vals!} head) (symbol? (second form)))
      (wrap (list 'let ['worlds-value rewritten]
                  (list 'worlds-var n (str (second form)) (second form))
                  'worlds-value))
      :else (wrap rewritten))))

(defn lines-item [form n]
  (if (line-of form)
    (lines-statement form)
    (lines-rewrite form n)))

(register-pass!
 {:rewrite (fn [forms] (map #(lines-item % nil) forms))
  :runtime ["events.clj" "lines-runtime.clj"]})
