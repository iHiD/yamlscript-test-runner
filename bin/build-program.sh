#!/usr/bin/env bash

# Synopsis:
# Check the program in a folder once, and prepare the files that
# bin/run-program.sh runs.

# Arguments:
# $1: path to the folder that holds the program, with main.ys as its entry file

# Output:
# Nothing if the program compiles.
# Otherwise the compiler's errors on the error output, and its exit code.
# The files to run are left in .build inside the folder.
# If the program can be laid out with its lines, .build/main.clj is the copy
# that bin/run-program.sh runs, and it sends each print with its line.

# Example:
# ./bin/build-program.sh path/to/program/folder/

if [[ -z $1 ]]; then
    echo "usage: $0 path/to/program/folder/" >&2
    exit 1
fi

if [ -n "${INTEROP_CALLS:-}" ]; then
    printf '@launched\tprograms.stdout\tprograms.stdout_per_line\n' > "${INTEROP_CALLS}"
fi

bin=$(cd "$(dirname "$0")" && pwd)

cd "$1" || exit 1

# Compiling runs none of the program, so it has no use for the caller's pipes.
unset INTEROP_CALLS INTEROP_REPLIES

# Compile the program as the student wrote it, so an error shows the student's
# own text.
ys-0 --compile main.ys > /dev/null || exit

mkdir -p .build
cp ./*.ys .build/

# A caller's library can come with preprocess.ys, which rewrites the program
# in .build so that each call to the library carries its line number.
# If the rewritten program doesn't compile, the program runs as the student
# wrote it.
# ys takes a relative path that starts with a dot for an expression, so the
# path is absolute.
if [[ -f preprocess.ys ]] &&
    ! { ys-0 preprocess.ys .build > /dev/null 2>&1 &&
        ys-0 --compile "$PWD/.build/main.ys" > /dev/null 2>&1; }; then
    cp ./*.ys .build/
fi

# ys compiles YS to Clojure with none of the YAML's lines, so bin/layout.clj
# writes the Clojure with each statement on its line of main.ys, and its
# passes add the calls that send events.
# If the program can't be laid out, it runs as before, and its prints are
# plain output.
if [[ -f .build/main.clj ]]; then
    rm .build/main.clj
fi
ys-0 -C "$bin/layout.clj" "$bin" "$PWD/.build/main.ys" "$PWD/.build/main.clj" \
    prints > /dev/null 2>&1
exit 0
