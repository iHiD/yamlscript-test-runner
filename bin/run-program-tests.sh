#!/usr/bin/env bash

# Synopsis:
# Test bin/build-program.sh and bin/run-program.sh by building the programs in
# program-tests and running one of them with a stand-in for the caller on the
# other end of the two named pipes.

# Output:
# One line per test, and the differences for each test that fails.

# Example:
# ./bin/run-program-tests.sh

exit_code=0

report() {
    if [[ $2 == "$3" ]]; then
        echo "$1: passed"
    else
        echo "$1: failed"
        echo "expected '$2', got '$3'"
        exit_code=1
    fi
}

# Copies a program to a new folder, because the build writes into the
# program's folder.
copy_of() {
    copy=$(mktemp -d)
    cp "program-tests/$1"/* "$copy"
    echo "$copy"
}

# Runs the program, answers each call with the next argument (or "ok" once
# they run out), and compares the calls, the output and the exit code.
check() {
    name=$1
    program_dir=$2
    expected=$(printf 'calls:\n%b\noutput:\n%s\nexit code: %s' "$3" "$4" "$5")
    shift 5
    work_dir=$(mktemp -d)
    mkfifo "$work_dir/calls" "$work_dir/replies"
    : > "$work_dir/received"

    INTEROP_CALLS=$work_dir/calls INTEROP_REPLIES=$work_dir/replies \
        bin/run-program.sh "$program_dir" > "$work_dir/output" 2>&1 &
    pid=$!

    # Opening the replies pipe for reading as well means the open doesn't wait
    # for the program, which never opens it if it makes no calls.
    exec 3< "$work_dir/calls" 4<> "$work_dir/replies"
    while IFS= read -r line <&3; do
        echo "$line" >> "$work_dir/received"
        case "$line" in @*) continue ;; esac
        printf '%b\n' "${1:-ok}" >&4
        [[ $# -gt 0 ]] && shift
    done
    exec 3<&- 4>&-

    wait "$pid"
    actual_exit_code=$?
    actual=$(printf 'calls:\n%s\noutput:\n%s\nexit code: %s' \
        "$(< "$work_dir/received")" "$(< "$work_dir/output")" \
        "$actual_exit_code")
    report "$name" "$expected" "$actual"
}

maze=$(copy_of maze)
output=$(bin/build-program.sh "$maze" 2>&1)
report "a program that compiles builds with no output" "0: " "$?: $output"

check "calls carry their lines and replies reach the program" "$maze" \
    '@launched\tprograms.stdout\tprograms.stdout_per_line\nprogram_started\t0\nmove\t5\ncan_move\t6\nturn_left\t7\n@stdout_written\t9\tfinished\\n' "finished" 3 \
    'ok' 'ok' 'ok\ttrue' 'ok'

check "a false reply takes the other branch" "$maze" \
    '@launched\tprograms.stdout\tprograms.stdout_per_line\nprogram_started\t0\nmove\t5\ncan_move\t6\nturn_right\t8\n@stdout_written\t9\tfinished\\n' "finished" 3 \
    'ok' 'ok' 'ok\tfalse' 'ok'

check "an error reply stops the program with exit code 1" "$maze" \
    '@launched\tprograms.stdout\tprograms.stdout_per_line\nprogram_started\t0\nmove\t5' "" 1 \
    'ok' 'error\tYou walked into a wall'

check "a done reply stops the program with exit code 0" "$maze" \
    '@launched\tprograms.stdout\tprograms.stdout_per_line\nprogram_started\t0\nmove\t5' "" 0 \
    'ok' 'done'

printing=$(copy_of stdout)
bin/build-program.sh "$printing" > /dev/null 2>&1
check "each print is sent with its line" "$printing" \
    '@launched\tprograms.stdout\tprograms.stdout_per_line\n@stdout_written\t4\tHello, Ann\\n\n@stdout_written\t7\ta\n@stdout_written\t8\tb\n@stdout_written\t10\t1\\n\n@stdout_written\t10\t2\\n' \
    "$(printf 'Hello, Ann\nab1\n2')" 0

broken=$(copy_of compile-error)
output=$(bin/build-program.sh "$broken" 2>&1)
status=$?
report "a compile error fails the build" 1 "$status"
report "a compile error names its line" " in reader, line 4, column 6:" \
    "$(echo "$output" | grep -m 1 'in reader')"

output=$(bin/run-program.sh "$broken" 2>&1)
report "a program that was not built does not run" \
    "1: The program has not been built. Run bin/build-program.sh first." \
    "$?: $output"

exit $exit_code
