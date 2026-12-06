#!/usr/bin/env python3
"""Informational CI mode suggestion. This module never selects or skips tests."""

import argparse
import json
from pathlib import PurePosixPath
import re
import sys


_HUNK = re.compile(r'^@@ -(\d+)(?:,(\d+))? \+(\d+)(?:,(\d+))? @@(?:.*)$')
_DOC_EXTENSIONS = {'.md', '.rst', '.txt', '.adoc'}


def _result(mode, reason):
    return {
        'mode': mode,
        'informational_only': True,
        'automated_test_selection': False,
        'required_checks': 'unchanged',
        'reasons': [reason],
    }


def _complete_patch_counts(patch):
    """Return (additions, deletions) only for a complete unified diff patch."""
    if not isinstance(patch, str) or not patch:
        return None

    additions = 0
    deletions = 0
    expected_old = expected_new = 0
    actual_old = actual_new = 0
    in_hunk = False

    def finish_hunk():
        return actual_old == expected_old and actual_new == expected_new

    for line in patch.splitlines():
        match = _HUNK.match(line)
        if match:
            if in_hunk and not finish_hunk():
                return None
            in_hunk = True
            expected_old = int(match.group(2) or 1)
            expected_new = int(match.group(4) or 1)
            actual_old = actual_new = 0
            continue

        if not in_hunk:
            if line.startswith(('diff --git ', 'index ', '--- ', '+++ ')) or line == r'\ No newline at end of file':
                continue
            return None

        if line.startswith('+'):
            additions += 1
            actual_new += 1
        elif line.startswith('-'):
            deletions += 1
            actual_old += 1
        elif line.startswith(' '):
            actual_old += 1
            actual_new += 1
        elif line == r'\ No newline at end of file':
            continue
        else:
            return None

    if not in_hunk or not finish_hunk():
        return None
    return additions, deletions


def classify_changed_files(change_set):
    """Suggest DOCS only when the caller proves complete file-list pagination.

    `expected_file_count` must come from the pull request metadata, and
    `pagination_complete` may be true only after the caller has followed every
    files-page link to its end. Without both, the conservative result is FULL.
    This suggestion is informational and never selects or skips tests.
    """
    required_keys = {'files', 'expected_file_count', 'pagination_complete'}
    if not isinstance(change_set, dict) or set(change_set) != required_keys:
        return _result('FULL', 'missing_completeness_evidence')

    changed_files = change_set.get('files')
    if change_set.get('pagination_complete') is not True:
        return _result('FULL', 'file_pagination_not_confirmed_complete')
    expected_file_count = change_set.get('expected_file_count')
    if type(expected_file_count) is not int or expected_file_count < 0:
        return _result('FULL', 'missing_expected_file_count')
    if not isinstance(changed_files, list) or not changed_files:
        return _result('FULL', 'missing_or_empty_change_list')
    if len(changed_files) != expected_file_count:
        return _result('FULL', 'file_count_does_not_match_pull_request_metadata')

    seen_filenames = set()
    for item in changed_files:
        if not isinstance(item, dict):
            return _result('FULL', 'malformed_change_record')

        filename = item.get('filename')
        if not isinstance(filename, str) or not filename or '\\' in filename:
            return _result('FULL', 'missing_or_unsafe_filename')
        raw_segments = filename.split('/')
        if any(part in {'', '.', '..'} for part in raw_segments):
            return _result('FULL', 'unsafe_filename')
        if filename in seen_filenames:
            return _result('FULL', 'duplicate_filename_in_change_list')
        seen_filenames.add(filename)
        path = PurePosixPath(filename)
        if path.is_absolute() or any(part in {'.', '..'} for part in path.parts):
            return _result('FULL', 'unsafe_filename')
        if len(path.parts) < 2 or path.parts[0] != 'docs' or path.suffix.lower() not in _DOC_EXTENSIONS:
            return _result('FULL', 'non_document_change')

        status = item.get('status')
        if not isinstance(status, str) or status not in {'added', 'modified'}:
            return _result('FULL', 'invalid_or_unsupported_file_status')
        if item.get('previous_filename'):
            return _result('FULL', 'file_added_removed_or_renamed')

        additions = item.get('additions')
        deletions = item.get('deletions')
        if type(additions) is not int or additions < 0 or type(deletions) is not int or deletions < 0:
            return _result('FULL', 'missing_or_invalid_change_counts')

        counts = _complete_patch_counts(item.get('patch'))
        if counts is None:
            return _result('FULL', 'missing_or_incomplete_patch')
        if counts != (additions, deletions):
            return _result('FULL', 'patch_counts_do_not_match_metadata')
        if additions + deletions == 0:
            return _result('FULL', 'empty_change')

    return _result('DOCS', 'all_changes_are_complete_docs_text_patches')


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument(
        'input', nargs='?', default='-',
        help='JSON completeness envelope with files, expected_file_count and pagination_complete, or - for stdin',
    )
    args = parser.parse_args(argv)

    try:
        if args.input == '-':
            payload = json.load(sys.stdin)
        else:
            with open(args.input, encoding='utf-8') as source:
                payload = json.load(source)
        result = classify_changed_files(payload)
    except (OSError, UnicodeError, json.JSONDecodeError):
        result = _result('FULL', 'unreadable_or_invalid_json')

    print(json.dumps(result, sort_keys=True))


if __name__ == '__main__':
    main()
