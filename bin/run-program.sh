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

bin=$(cd "$(dirname "$0")" && pwd)

cd "$1" || exit 1

# bin/build-program.sh leaves .build/main.clj if it could lay the program out
# with its lines, and that copy sends a line event before each statement and
# each print with its line.
features=$'programs.stdout\tprograms.structured_errors'
if [[ -f .build/main.clj ]]; then
    features=$'programs.stdout\tprograms.executed_lines\tprograms.structured_errors\tprograms.stdout_per_line'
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
# bin/build-program.sh leaves .build/main.clj if it could lay the program out
# with its lines. Run with -S, ys prints the call stack of an error, with
# those lines, and bin/errors.pl turns it into events and prints the error as
# plain ys would.
if [[ -f .build/main.clj ]]; then
    exec 3>&1
    ys-0 -S -C "$PWD/.build/main.clj" 2>&1 1>&3 3>&- |
        "$bin/errors.pl" "$PWD/.build/main.clj"
    exit "${PIPESTATUS[0]}"
fi
exec ys-0 "$PWD/.build/main.ys"
