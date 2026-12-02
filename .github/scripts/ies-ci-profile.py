#!/usr/bin/env python3
"""Conservative PR-only CI selection; never reduce product publication checks."""
import argparse
import re
import subprocess

DOCS = frozenset({
    'AGENTS.md',
    'docs/ENGINEERING_SYSTEM.md',
    'docs/CODE_MAP.md',
    '.agents/skills/immopilot-workflow/SKILL.md',
    '.agents/skills/immopilot-prompt-master/SKILL.md',
})


def select(event, paths, regular=True):
    if event == 'pull_request' and paths and regular and all(path in DOCS for path in paths):
        return 'DOCS'
    return 'FULL'


def changed_paths(base):
    if not re.fullmatch(r'[0-9a-f]{40}', base):
        return None, False
    try:
        raw = subprocess.check_output(['git', 'diff', '--raw', '--no-renames', '-z', base, 'HEAD', '--'])
        if not raw:
            return [], True
        fields = raw[:-1].split(b'\0') if raw.endswith(b'\0') else []
        if not fields or len(fields) % 2:
            return None, False
        paths = []
        for meta, path in zip(fields[::2], fields[1::2]):
            mode = meta.split()
            if len(mode) != 5 or mode[0] not in (b':000000', b':100644') or mode[1] != b'100644' or mode[4] not in (b'A', b'M'):
                return None, False
            paths.append(path.decode('utf-8', errors='strict'))
        return paths, True
    except (OSError, subprocess.CalledProcessError, UnicodeError):
        return None, False


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument('--event', required=True)
    parser.add_argument('--base', default='')
    args = parser.parse_args()
    if args.event != 'pull_request':
        print('FULL')
        return
    paths, regular = changed_paths(args.base)
    print(select(args.event, paths, regular))


if __name__ == '__main__':
    main()
