#!/usr/bin/env perl

# Synopsis:
# Reads the error output of `ys -S -C main.clj`, passes it on, and sends the
# error that ended the program as @error_raised, with an @error_frame_added
# for each function of main.ys that was running.

# Arguments:
# $1: the path of the laid-out main.clj, whose lines are the lines of main.ys

# Environment:
# INTEROP_CALLS is the path of the calls pipe.

# Output:
# The error output as plain ys prints it: everything the program wrote, then
# "Error: <message>" in place of -S's call stack.

# -S prints the error, then the data SCI keeps about it, then a Java stack:
#   Error: clojure.lang.ExceptionInfo: Divide by zero
#   {:type :sci/error, :line 5, ..., :sci.impl/callstack #object[clojure.lang.Volatile 0x7bb {:status :ready, :val ({:line 8, :file "/x/main.clj", :sci.impl/f-meta {:name f, :ns #object[sci.lang.Namespace 0x53 "main"], ...}} ...)}], :file "/x/main.clj"}
#    at sci.impl.utils$rethrow_with_location_of_node.invokeStatic (utils.cljc:135)
#       sci.impl.analyzer$return_call$reify__5210.eval (analyzer.cljc:1422)
# Each entry of the call stack is a call made on a line, with the function it
# called. So a call on a line of main.clj is a frame, in the function that the
# last call to a function of main.clj entered.
#
# The arm64 Linux build of ys 0.1.96 gives SCI's data for an unknown name
# only. For any other error it prints the Java exception, as in
#   Error: java.lang.ArithmeticException: Divide by zero
# so the error is sent with the exception's class as its type, and no line.

use strict;
use warnings;

my $main = shift @ARGV;
my $max_frames = 50;

my $state = 'output';
my @message;
my $data;
my $type = '';

while (my $line = <STDIN>) {
    chomp $line;
    if ($state eq 'output') {
        if ($line =~ /^Error: ((?:[\w\$]+\.)+([\w\$]+)): (.*)$/) {
            $type = $1 eq 'clojure.lang.ExceptionInfo' ? '' : $2;
            @message = ($3);
            $state = 'message';
        } else {
            print STDERR "$line\n";
        }
    } elsif ($state eq 'message') {
        if ($line =~ /^\{:type :sci\/error, /) {
            $data = $line;
            $state = 'stack';
        } elsif ($line =~ /^ at /) {
            $state = 'stack';
        } else {
            push @message, $line;
        }
    } elsif ($state eq 'stack') {
        next if $line =~ /^ at / || $line =~ /^    /;
        report();
        $state = 'output';
        print STDERR "$line\n";
    }
}
report() if $state ne 'output';

sub report {
    return unless @message;
    my $text = join("\n", @message);
    print STDERR "Error: $text\n";
    $text =~ s/\n+$//;
    $text = '' if $text eq 'null';
    send_error($text, $type, defined $data ? $data : '');
    @message = ();
    undef $data;
    $type = '';
}

sub escape {
    my ($field) = @_;
    $field =~ s/\\/\\\\/g;
    $field =~ s/\t/\\t/g;
    $field =~ s/\n/\\n/g;
    $field =~ s/\r/\\r/g;
    return $field;
}

# Reads a Clojure string literal's text.
sub unquote {
    my ($literal) = @_;
    $literal =~ s/^"|"$//g;
    $literal =~ s/\\(.)/$1 eq 'n' ? "\n" : $1 eq 't' ? "\t" : $1/ge;
    return $literal;
}

# Splits the call stack's list into the text of each of its maps.
sub entries {
    my ($text) = @_;
    my @found;
    my ($depth, $start) = (0, undef);
    my $i = 0;
    while ($i < length $text) {
        my $c = substr($text, $i, 1);
        if ($c eq '"') {
            $i++;
            while ($i < length $text && substr($text, $i, 1) ne '"') {
                $i++ if substr($text, $i, 1) eq '\\';
                $i++;
            }
        } elsif ($c =~ /[\{\[\(]/) {
            $start = $i if $depth == 0 && $c eq '{';
            $depth++;
        } elsif ($c =~ /[\}\]\)]/) {
            $depth--;
            return @found if $depth < 0;
            push @found, substr($text, $start, $i - $start + 1) if $depth == 0 && defined $start;
            undef $start if $depth == 0;
        }
        $i++;
    }
    return @found;
}

# The line, file, called function, and the called function's namespace and
# file, of one entry. Strings are swapped out first, so braces in them can't
# be miscounted.
sub entry {
    my ($text) = @_;
    my @strings;
    $text =~ s/("(?:[^"\\]|\\.)*")/push @strings, unquote($1); "\"S" . $#strings . "\""/ge;
    my %entry;
    if ($text =~ /:sci\.impl\/f-meta \{/) {
        my $begin = $-[0];
        my $open = $+[0] - 1;
        my ($depth, $end) = (0, $open);
        for my $j ($open .. length($text) - 1) {
            my $c = substr($text, $j, 1);
            $depth++ if $c eq '{';
            $depth-- if $c eq '}';
            if ($depth == 0) { $end = $j; last; }
        }
        my $meta = substr($text, $open, $end - $open + 1);
        substr($text, $begin, $end - $begin + 1) = '';
        $entry{name} = $1 if $meta =~ /:name ([^\s,\}]+)/;
        $entry{ns} = $strings[$1] if $meta =~ /:ns #object\[sci\.lang\.Namespace 0x\w+ "S(\d+)"\]/;
        $entry{defined_in} = $strings[$1] if $meta =~ /:file "S(\d+)"/;
    }
    $entry{line} = $1 if $text =~ /:line (\d+)/;
    $entry{file} = $strings[$1] if $text =~ /:file "S(\d+)"/;
    return \%entry;
}

# The index of the bracket that closes the one at $open, skipping strings.
sub closing {
    my ($text, $open) = @_;
    my $depth = 0;
    for (my $i = $open; $i < length $text; $i++) {
        my $c = substr($text, $i, 1);
        if ($c eq '"') {
            $i++;
            while ($i < length $text && substr($text, $i, 1) ne '"') {
                $i++ if substr($text, $i, 1) eq '\\';
                $i++;
            }
        } elsif ($c =~ /[\{\[\(]/) {
            $depth++;
        } elsif ($c =~ /[\}\]\)]/) {
            $depth--;
            return $i if $depth == 0;
        }
    }
    return length($text) - 1;
}

sub send_error {
    my ($text, $type, $data) = @_;
    my $kind = $text =~ /^(Could not resolve symbol|Unable to resolve)/ ? 'compile' : 'runtime';

    # The error's own line and file are in the data outside the call stack.
    my $outer = $data;
    if ($outer =~ /:sci\.impl\/callstack #object\[/) {
        my $begin = $-[0];
        substr($outer, $begin, closing($outer, $+[0] - 1) - $begin + 1) = '';
    }
    my ($top_line, $top_file);
    $top_line = $1 if $outer =~ /^\{:type :sci\/error, :line (\d+),/;
    $top_file = unquote($1) if $outer =~ /:file ("(?:[^"\\]|\\.)*")/;

    my @frames;
    if ($data =~ /:sci\.impl\/callstack #object\[clojure\.lang\.Volatile 0x\w+ \{:status :ready, :val \(/) {
        # Calls nested in one line, as in say(nth(xs 5)), are one frame, with
        # the innermost call's line.
        my ($function, $entered, $framed) = ('', 0, -1);
        for my $text (entries(substr($data, $+[0]))) {
            my $e = entry($text);
            if (defined $e->{line} && defined $e->{file} && $e->{file} eq $main && $e->{line} > 1) {
                pop @frames if $framed == $entered;
                push @frames, [$e->{line}, $function];
                $framed = $entered;
            }
            if (defined $e->{name} && defined $e->{ns} && $e->{ns} eq 'main'
                && defined $e->{defined_in} && $e->{defined_in} eq $main) {
                $function = $e->{name};
                $entered++;
            }
        }
    }
    @frames = reverse @frames;
    splice(@frames, $max_frames) if @frames > $max_frames;

    my $line = '';
    if (defined $top_line && defined $top_file && $top_file eq $main && $top_line > 1) {
        $line = $top_line;
    } elsif (@frames) {
        $line = $frames[0][0];
    }

    my $calls = $ENV{INTEROP_CALLS};
    return unless $calls;
    open(my $pipe, '>>', $calls) or return;
    print $pipe join("\t", '@error_raised', $kind, $line, $type, escape($text)) . "\n";
    if ($kind eq 'runtime') {
        print $pipe join("\t", '@error_frame_added', $_->[0], 'main.ys', escape($_->[1])) . "\n" for @frames;
    }
    close $pipe;
}
