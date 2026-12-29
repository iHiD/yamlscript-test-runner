;; Sends the error that stopped main.ys compiling as @error_raised.
;;
;; A YAML error names its line and column, as in "in reader, line 4,
;; column 6:", and has the kind syntax. YAML often names two places, where
;; the thing it was reading started and where it gave up. After "while
;; parsing" the second place is the nearer one to the mistake, and otherwise
;; the first.
;;
;; An error from the YS compiler, such as "Invalid 'if' form", names no line
;; and has the kind compile. Its line is found by compiling main.ys up to the
;; end of each top-level statement in turn: the first statement that gives the
;; same error is the one that has it.
;;
;; Usage: ys -C bin/compile-errors.clj <main.ys> <the compiler's error output>

(defn escape [text]
  (-> (str text)
      (str/replace "\\" "\\\\")
      (str/replace "\t" "\\t")
      (str/replace "\n" "\\n")
      (str/replace "\r" "\\r")))

(defn send! [fields]
  (when-let [path (System/getenv "INTEROP_CALLS")]
    (let [out (io/writer path :append true)]
      (binding [*out* out]
        (println (str/join "\t" (map escape fields)))
        (flush)))))

(defn places [text]
  (map (fn [[_ line column]] [(parse-long line) (parse-long column)])
       (re-seq #"in reader, line (\d+), column (\d+):" text)))

(defn compile-error [text]
  (try (ys.ys/compile text) nil
       (catch Exception e (ex-message e))))

(defn top-level-starts [lines]
  (keep-indexed (fn [i line] (when (re-find #"^[^\s#!-][^#]*:(\s|$)" line) i)) lines))

(defn statement-line
  "The line of the first top-level statement that gives the same error."
  [lines message]
  (let [starts (vec (top-level-starts lines))]
    (some (fn [k]
            (let [end (get starts (inc k) (count lines))
                  error (compile-error (str/join "\n" (subvec lines 0 end)))]
              (when (and error (str/includes? message (str/trim error)))
                (inc (starts k)))))
          (range (count starts)))))

(let [[main-file output-file] ARGV
      lines (vec (str/split (slurp main-file) #"\n" -1))
      raw (str/trim (slurp output-file))
      message (str/trim (str/replace-first raw #"^Compile error: " ""))
      found (places raw)]
  (if (seq found)
    (let [[line column] (if (and (str/starts-with? message "while parsing") (second found))
                          (second found)
                          (first found))
          ;; A place after the end of the file, as for an unclosed bracket,
          ;; goes on the last line, with no column.
          last-line (count (str/split (str/trimr (slurp main-file)) #"\n"))
          [line column] (if (> line last-line) [last-line nil] [line column])
          [context & more] (str/split-lines message)
          problem (first (remove #(or (str/starts-with? % " ") (str/blank? %)) more))]
      (send! (concat ["@error_raised" "syntax" line "" (if problem (str problem " " context) context)]
                     (when column ["start_column" column])
                     ["raw" raw])))
    (send! ["@error_raised" "compile" (or (statement-line lines message) "") "" message "raw" raw])))
