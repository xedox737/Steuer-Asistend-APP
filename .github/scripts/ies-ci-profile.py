#!/usr/bin/env python3
"""Conservative PR-only CI selection; never reduce product publication checks."""
import argparse
import re
import subprocess

DOCS = frozenset({
    'AGENTS.md',
    'docs/ENGINEERING_SYSTEM.md',
    'docs/CODE_MAP.md',
    'docs/IES_EVIDENCE.md',
    '.agents/skills/immopilot-workflow/SKILL.md',
    '.agents/skills/immopilot-prompt-master/SKILL.md',
})


# These tools do not select tests, change product code or publish artifacts.
# Selector, workflow, signing and other CI safety files remain FULL.
ENGINEERING = frozenset({
    '.github/scripts/ies-tools.py',
    '.github/scripts/tests/test_ies_tools.py',
})


def select(event, paths, regular=True):
    if event != 'pull_request' or not paths or not regular:
        return 'FULL'
    if all(path in DOCS for path in paths):
        return 'DOCS'
    if all(path in DOCS or path in ENGINEERING for path in paths):
        return 'ENGINEERING'
    return 'FULL'


def changed_paths(base):
    if not re.fullmatch(r'[0-9a-f]{40}', base):
        return None, False
    try:
        # The checked-out PR merge must descend from the trusted base.
        subprocess.run(['git', 'merge-base', '--is-ancestor', base, 'HEAD'],
                       check=True, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
        raw = subprocess.check_output(['git', 'diff', '--raw', '--no-renames',
                                       '--no-ext-diff', '--no-textconv', '--ignore-submodules=none',
                                       '-z', base, 'HEAD', '--'])
        if not raw:
            return [], True
        fields = raw[:-1].split(b'\0') if raw.endswith(b'\0') else []
        if not fields or len(fields) % 2:
            return None, False
        paths = []
        for meta, path in zip(fields[::2], fields[1::2]):
            mode = meta.split()
            if (len(mode) != 5 or mode[1] != b'100644' or not path or
                    (mode[0], mode[4]) not in ((b':000000', b'A'), (b':100644', b'M'))):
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
