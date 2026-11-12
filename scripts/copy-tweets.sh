#!/usr/bin/env bash

cd $(git rev-parse --show-toplevel)

if [[ $# -ne 1 ]]; then
    echo "Usage: $0 <cip-host>"
    exit 1
fi

scp $1:/proj/i4mw/pub/code/misc/aufgabe2/tweets/tweets.dump tweets.dump
