;; Sends events on the calls pipe. It opens its own end of the pipe, and
;; flushes after each event, so the events and the world's calls reach the
;; caller in the order they happen.

(def worlds-calls
  (when-let [path (System/getenv "INTEROP_CALLS")]
    (io/writer path :append true)))

(defn worlds-escape [text]
  (-> (str text)
      (str/replace "\\" "\\\\")
      (str/replace "\t" "\\t")
      (str/replace "\n" "\\n")
      (str/replace "\r" "\\r")))

(defn worlds-send [& fields]
  (when worlds-calls
    (binding [*out* worlds-calls]
      (println (str/join "\t" fields))
      (flush))))
