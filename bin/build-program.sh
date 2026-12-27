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

# Example:
# ./bin/build-program.sh path/to/program/folder/

if [[ -z $1 ]]; then
    echo "usage: $0 path/to/program/folder/" >&2
    exit 1
fi

if [ -n "${INTEROP_CALLS:-}" ]; then
    printf '@launched\tprograms.stdout\n' > "${INTEROP_CALLS}"
fi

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
    ys-0 preprocess.ys .build > /dev/null 2>&1 &&
    ys-0 --compile "$PWD/.build/main.ys" > /dev/null 2>&1; then
    exit 0
fi

cp ./*.ys .build/
