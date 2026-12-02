#!/usr/bin/env python3
"""Small, deterministic repository tools; no network or model calls."""
import argparse
import json
import pathlib
import subprocess
import tempfile
import xml.etree.ElementTree as ET

ROOT = pathlib.Path(__file__).resolve().parents[2]


def index(query, limit):
    results = []
    matches = 0
    # Keep only the requested lines in memory, but count all literal matches.
    # A separate stderr file avoids blocking when stdout and stderr fill together.
    with tempfile.TemporaryFile(mode='w+t', encoding='utf-8') as errors:
        with subprocess.Popen(
                ['git', 'grep', '-n', '-I', '-F', '-e', query, '--', 'app/src'],
                cwd=ROOT, stdout=subprocess.PIPE, stderr=errors, text=True) as process:
            for line in process.stdout:
                matches += 1
                if len(results) < limit:
                    results.append(line.rstrip('\r\n'))
            if process.wait() not in (0, 1):
                errors.seek(0)
                raise RuntimeError(errors.read())
    return {'matches': matches, 'results': results}


def reports(folder):
    files = sorted(pathlib.Path(folder).rglob('TEST-*.xml'))
    totals = dict(files=len(files), tests=0, failures=0, errors=0, skipped=0, placeholders=0)
    problems = []
    for path in files:
        for case in ET.parse(path).iter('testcase'):
            if case.get('classname', '').startswith('Gradle Test Run '):
                totals['placeholders'] += 1
                problems.append({'class': case.get('classname'), 'test': case.get('name'), 'status': 'placeholder'})
            else:
                totals['tests'] += 1
            for tag, key in [('failure', 'failures'), ('error', 'errors'), ('skipped', 'skipped')]:
                if case.find(tag) is not None:
                    totals[key] += 1
                    problems.append({'class': case.get('classname'), 'test': case.get('name'), 'status': tag})
    return dict(totals, problems=problems[:30], truncated=len(problems)>30)


def route(mode):
    return {'FAST': ['implementer'], 'STANDARD': ['implementer', 'reviewer-if-needed'],
            'CRITICAL': ['implementer', 'domain-reviewer', 'independent-reviewer-if-available']}[mode]


def main():
    parser = argparse.ArgumentParser()
    sub = parser.add_subparsers(dest='command', required=True)
    search = sub.add_parser('search')
    search.add_argument('query')
    search.add_argument('--limit', type=int, default=30)
    report = sub.add_parser('reports')
    report.add_argument('folder')
    routing = sub.add_parser('route')
    routing.add_argument('mode', choices=['FAST', 'STANDARD', 'CRITICAL'])
    args = parser.parse_args()
    if args.command == 'search':
        if not args.query or not 1 <= args.limit <= 200:
            parser.error('Nonempty query and limit 1..200 required')
        result = index(args.query, args.limit)
    elif args.command == 'reports':
        result = reports(args.folder)
    else:
        result = route(args.mode)
    print(json.dumps(result, ensure_ascii=False, indent=2))
    if args.command == 'reports' and (not result['tests'] or result['failures'] or result['errors']
                                      or result['skipped'] or result['placeholders']):
        raise SystemExit(1)


if __name__ == '__main__':
    main()
