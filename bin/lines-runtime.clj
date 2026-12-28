;; Sends a line event before each statement of main.ys runs, and a variable
;; event for each value a statement gives a name. bin/lines.clj puts the calls
;; into the program.

(def worlds-line-limit 10000)

(def worlds-lines (atom {:sent 0 :off (nil? worlds-calls) :seen {}}))

(defn worlds-line [n]
  (let [{:keys [sent off]} @worlds-lines]
    (when-not off
      (if (>= sent worlds-line-limit)
        (do (swap! worlds-lines assoc :off true)
            (worlds-send "@lines_stopped" n))
        (do (swap! worlds-lines assoc :sent (inc sent))
            (worlds-send "@line_started" n))))))

(defn worlds-lazy? [value]
  (and (instance? clojure.lang.LazySeq value) (not (realized? value))))

(defn worlds-text
  "How a value is shown. Each collection shows its first 20 items, three
  levels deep, and a lazy sequence that hasn't run yet isn't run."
  [value depth]
  (let [items (fn [open close xs show]
                (if (zero? depth)
                  (str open "..." close)
                  (let [shown (map show (take 20 xs))]
                    (str open (str/join " " shown) (when (seq (drop 20 xs)) " ...") close))))]
    (cond
      (fn? value) "<function>"
      (instance? clojure.lang.Atom value) (str "atom(" (worlds-text @value depth) ")")
      (worlds-lazy? value) "(...)"
      (map? value) (items "{" "}" value (fn [[k v]] (str (worlds-text k (dec depth)) " " (worlds-text v (dec depth)))))
      (vector? value) (items "[" "]" value #(worlds-text % (dec depth)))
      (set? value) (items "#{" "}" value #(worlds-text % (dec depth)))
      (seq? value) (items "(" ")" value #(worlds-text % (dec depth)))
      :else (pr-str value))))

(defn worlds-show [value]
  (let [shown (try (worlds-text value 3) (catch Exception _ "?"))]
    (if (> (count shown) 100) (str (subs shown 0 97) "...") shown)))

(defn worlds-var
  "Sends that line n gave name this value, and returns the value."
  [n name value]
  (when-not (:off @worlds-lines)
    (worlds-send "@variable_changed" n (worlds-escape name) (worlds-escape (worlds-show value))))
  value)

(defn worlds-turn
  "Sends a loop's value for name on each turn, when it has changed since the
  last turn of the loop with this place."
  [place n name value]
  (when-not (:off @worlds-lines)
    (let [shown (worlds-show value)]
      (when (not= shown (get-in @worlds-lines [:seen place name]))
        (swap! worlds-lines assoc-in [:seen place name] shown)
        (worlds-send "@variable_changed" n (worlds-escape name) (worlds-escape shown)))))
  value)

(defn worlds-forget
  "Starts a loop afresh, so its first turn sends every value."
  [place]
  (swap! worlds-lines update :seen dissoc place))
