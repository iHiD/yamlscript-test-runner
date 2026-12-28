;; Sends each print as an event with its line, then prints it.
;; YS's say, print, out and pp are compiled into ys, and they write to its
;; stdout whatever *out* is bound to here. So this builds the same text with
;; Clojure's println, or as pp would, sends it, and writes it with ys's own
;; out, which flushes it. A value too long for pp to print on one line is
;; passed to pp with no event.

(defn worlds-pr
  "The text pp gives a value that fits on one line. YS's maps keep their order,
  and pr-str shows them as #ordered/map, where pp shows {k v, k v}."
  [value]
  (cond
    (map? value) (str "{" (str/join ", " (map (fn [[k v]] (str (worlds-pr k) " " (worlds-pr v))) value)) "}")
    (vector? value) (str "[" (str/join " " (map worlds-pr value)) "]")
    (set? value) (str "#{" (str/join " " (map worlds-pr value)) "}")
    (seq? value) (str "(" (str/join " " (map worlds-pr value)) ")")
    :else (clojure.core/pr-str value)))

(defn worlds-print-text [kind args]
  (case kind
    :say (with-out-str (apply clojure.core/println args))
    ;; print here writes to ys's stdout too, so its text is println's without
    ;; the new line.
    (:print :out) (let [text (with-out-str (apply clojure.core/println args))]
                    (subs text 0 (dec (count text))))
    :pp (when (= 1 (count args))
          (let [text (worlds-pr (first args))]
            (when (and (< (count text) 70) (not (str/includes? text "\n")))
              (str text "\n"))))))

(defn worlds-print [n kind f & args]
  (let [text (when worlds-calls (worlds-print-text kind args))]
    (if text
      (do (worlds-send "@stdout_written" n (worlds-escape text))
          (ys.std/out text)
          nil)
      (apply f args))))
