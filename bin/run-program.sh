#!/usr/bin/env bash

# Synopsis:
# Run the program in a folder once, after bin/build-program.sh has prepared it.

# Arguments:
# $1: path to the folder that holds the program, with main.ys as its entry file

# Environment:
# INTEROP_CALLS and INTEROP_REPLIES are the paths of two named pipes, set by
# the caller.
# The program inherits them, and its library uses them to talk to the caller.

# Output:
# The program's output, error output and exit code.

# Example:
# INTEROP_CALLS=/tmp/calls INTEROP_REPLIES=/tmp/replies \
#   ./bin/run-program.sh path/to/program/folder/

if [[ -z $1 ]]; then
    echo "usage: $0 path/to/program/folder/" >&2
    exit 1
fi

cd "$1" || exit 1

# bin/build-program.sh leaves .build/main.clj if it could lay the program out
# with its lines, and that copy sends a line event before each statement.
features='programs.stdout'
if [[ -f .build/main.clj ]]; then
    features+=$'\tprograms.executed_lines'
fi

# The program inherits this open end of the calls pipe, so a caller that reads
# the pipe until it closes also reads the program's calls.
if [ -n "${INTEROP_CALLS:-}" ]; then
    exec 9> "${INTEROP_CALLS}"
    printf '@launched\t%s\n' "$features" >&9
fi

if [[ ! -f .build/main.ys ]]; then
    echo "The program has not been built. Run bin/build-program.sh first." >&2
    exit 1
fi

# ys takes a relative path that starts with a dot for an expression, so the
# paths are absolute.
if [[ -f .build/main.clj ]]; then
    exec ys-0 -C "$PWD/.build/main.clj"
fi
exec ys-0 "$PWD/.build/main.ys"
