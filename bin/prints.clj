;; The pass for programs.stdout_per_line, loaded by bin/layout.clj.
;; It turns each call to one of YS's print functions into a call to
;; worlds-print with the line of the statement it is in, so (say x) on
;; line 4 becomes (worlds-print 4 :say say x). A print function passed as a
;; value, as in (run! say xs), becomes one that knows its line.
;; If main.ys gives one of these names its own value anywhere, that name is
;; left alone.

(def prints-names '#{say print out pp})

(defn prints-shadowed
  "The print names that main.ys defines, binds or uses as a parameter."
  [forms]
  (let [found (atom #{})
        bind! #(swap! found into (names %))]
    (letfn [(walk [form]
              (cond
                (seq? form)
                (let [[head & args] form]
                  (cond
                    (contains? '#{def defn defn-} head) (swap! found conj (first args))
                    (contains? '#{let loop when-let if-let when-some if-some each for doseq dotimes binding} head)
                    (when (vector? (first args)) (run! bind! (take-nth 2 (first args))))
                    (= 'fn head) (run! #(cond (vector? %) (bind! %)
                                              (and (seq? %) (vector? (first %))) (bind! (first %))
                                              (symbol? %) (swap! found conj %))
                                       args))
                  (when (contains? '#{defn defn-} head)
                    (run! #(cond (vector? %) (bind! %)
                                 (and (seq? %) (vector? (first %))) (bind! (first %)))
                          args))
                  (run! walk form))
                (vector? form) (run! walk form)
                (map? form) (run! walk (mapcat identity form))
                :else nil))]
      (run! walk forms))
    (set (filter prints-names @found))))

(defn prints-rewrite [form n names]
  (let [n (or (line-of form) n)
        again #(prints-rewrite % n names)]
    (keep-meta
     (cond
       (seq? form)
       (let [[head & args] form]
         (cond
           (contains? '#{quote var} head) form
           (and n (contains? names head))
           (list* 'worlds-print n (keyword head) head (map again args))
           :else
           (apply list (again head)
                  (map #(if (and n (contains? names %))
                          (list 'partial 'worlds-print n (keyword %) %)
                          (again %))
                       args))))
       (vector? form) (mapv again form)
       (map? form) (into {} (map (fn [[k v]] [(again k) (again v)]) form))
       :else form)
     form)))

(register-pass!
 {:rewrite (fn [forms]
             (let [names (apply disj prints-names (prints-shadowed forms))]
               (map #(prints-rewrite % nil names) forms)))
  :runtime ["events.clj" "prints-runtime.clj"]})
