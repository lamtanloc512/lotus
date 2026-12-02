#!/usr/bin/env python3
# SPIKE for task 5.1. Reads run.sh's output on stdin and prints the median of each number per engine and file.
import re, sys, statistics
runs = {}
for line in sys.stdin:
    m = re.match(r'(lexer|ts|tm) (\w+) ', line)
    if not m:
        continue
    key = (m.group(2), m.group(1))
    for name, value in re.findall(r'(\w+)=([\d.]+)(?:ms|MB)', line):
        runs.setdefault(key, {}).setdefault(name, []).append(float(value))
for (lang, engine), metrics in sorted(runs.items()):
    cells = ' '.join(f'{k}={statistics.median(v):g}' for k, v in metrics.items())
    print(f'{lang:10} {engine:5} n={len(next(iter(metrics.values())))} {cells}')
