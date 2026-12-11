import importlib.util
import io
import json
from pathlib import Path
import unittest
from contextlib import redirect_stdout
from unittest.mock import patch

MODULE = Path(__file__).parents[1] / 'adaptive_ci_shadow.py'
spec = importlib.util.spec_from_file_location('adaptive_ci_shadow', MODULE)
shadow = importlib.util.module_from_spec(spec)
spec.loader.exec_module(shadow)


def change(filename, patch, *, status='modified', additions=1, deletions=0, previous_filename=None):
    return {
        'filename': filename,
        'status': status,
        'additions': additions,
        'deletions': deletions,
        'patch': patch,
        'previous_filename': previous_filename,
    }


def complete_change_set(files):
    return {
        'files': files,
        'expected_file_count': len(files),
        'pagination_complete': True,
    }


class AdaptiveCiShadowTest(unittest.TestCase):
    def test_complete_docs_text_diff_recommends_docs_but_never_filters_tests(self):
        result = shadow.classify_changed_files(complete_change_set([
            change('docs/guide.md', '@@ -1 +1,3 @@\n old\n+new\n+more', additions=2)
        ]))
        self.assertEqual('DOCS', result['mode'])
        self.assertTrue(result['informational_only'])
        self.assertFalse(result['automated_test_selection'])
        self.assertEqual('unchanged', result['required_checks'])

    def test_docs_content_replacement_is_docs_when_patch_is_complete(self):
        result = shadow.classify_changed_files(complete_change_set([
            change('docs/guide.md', '@@ -1 +1 @@\n-old\n+new', additions=1, deletions=1)
        ]))
        self.assertEqual('DOCS', result['mode'])

    def test_code_or_mixed_changes_fall_back_to_full(self):
        docs = change('docs/guide.md', '@@ -1 +1,3 @@\n old\n+new\n+more', additions=2)
        code = change('app/src/main/App.kt', '@@ -1 +1 @@\n-old\n+new', additions=1, deletions=1)
        self.assertEqual('FULL', shadow.classify_changed_files(complete_change_set([docs, code]))['mode'])

    def test_file_deletion_and_rename_fall_back_to_full(self):
        deleted = change('docs/old.md', '@@ -1 +0,0 @@\n-old', status='removed', additions=0, deletions=1)
        renamed = change('docs/new.md', '@@ -1 +1 @@\n-old\n+new', status='renamed', additions=1, deletions=1,
                         previous_filename='docs/old.md')
        self.assertEqual('FULL', shadow.classify_changed_files(complete_change_set([deleted]))['mode'])
        self.assertEqual('FULL', shadow.classify_changed_files(complete_change_set([renamed]))['mode'])

    def test_missing_or_truncated_patch_falls_back_to_full(self):
        missing = change('docs/guide.md', None)
        truncated = change('docs/guide.md', '@@ -1 +1 @@\n+partial', additions=4)
        self.assertEqual('FULL', shadow.classify_changed_files(complete_change_set([missing]))['mode'])
        self.assertEqual('FULL', shadow.classify_changed_files(complete_change_set([truncated]))['mode'])

    def test_binary_or_non_document_files_fall_back_to_full(self):
        binary = change('docs/diagram.png', None)
        self.assertEqual('FULL', shadow.classify_changed_files(complete_change_set([binary]))['mode'])
        self.assertEqual('FULL', shadow.classify_changed_files(complete_change_set([
            change('README.md', '@@ -1 +1,3 @@\n old\n+new\n+more', additions=2)
        ]))['mode'])

    def test_empty_invalid_or_unsafe_paths_fall_back_to_full(self):
        self.assertEqual('FULL', shadow.classify_changed_files(complete_change_set([]))['mode'])
        self.assertEqual('FULL', shadow.classify_changed_files(None)['mode'])
        traversal = change('docs/../app/build.gradle.kts', '@@ -1 +1 @@\n-old\n+new', additions=1, deletions=1)
        dot_segment = change('docs/./guide.md', '@@ -1 +1 @@\n-old\n+new', additions=1, deletions=1)
        self.assertEqual('FULL', shadow.classify_changed_files(complete_change_set([traversal]))['mode'])
        self.assertEqual('FULL', shadow.classify_changed_files(complete_change_set([dot_segment]))['mode'])

    def test_unhashable_api_status_falls_back_to_full_in_function_and_cli(self):
        invalid_status = change('docs/guide.md', '@@ -1 +1 @@\n-old\n+new', status=[], additions=1, deletions=1)
        self.assertEqual('FULL', shadow.classify_changed_files(complete_change_set([invalid_status]))['mode'])
        output = io.StringIO()
        payload = json.dumps(complete_change_set([invalid_status]))
        with patch('sys.stdin', io.StringIO(payload)), redirect_stdout(output):
            shadow.main([])
        self.assertEqual('FULL', json.loads(output.getvalue())['mode'])

    def test_patch_hunk_counts_must_match_change_metadata(self):
        wrong_metadata = change('docs/guide.md', '@@ -1,2 +1,3 @@\n one\n-two\n+two\n+three',
                                additions=1, deletions=1)
        malformed = change('docs/guide.md', 'not a unified diff', additions=1)
        self.assertEqual('FULL', shadow.classify_changed_files(complete_change_set([wrong_metadata]))['mode'])
        self.assertEqual('FULL', shadow.classify_changed_files(complete_change_set([malformed]))['mode'])

    def test_partial_or_unproven_file_list_always_falls_back_to_full(self):
        docs = [change('docs/guide.md', '@@ -1 +1 @@\n-old\n+new', additions=1, deletions=1)]
        partial = {'files': docs}
        wrong_count = complete_change_set(docs) | {'expected_file_count': 2}
        pagination_unproven = complete_change_set(docs) | {'pagination_complete': False}
        duplicate = complete_change_set(docs + docs)
        for candidate in ([*docs], partial, wrong_count, pagination_unproven, duplicate):
            with self.subTest(candidate=candidate):
                self.assertEqual('FULL', shadow.classify_changed_files(candidate)['mode'])

    def test_cli_bare_github_files_array_falls_back_to_full(self):
        docs = [change('docs/guide.md', '@@ -1 +1 @@\n-old\n+new', additions=1, deletions=1)]
        output = io.StringIO()
        with patch('sys.stdin', io.StringIO(json.dumps(docs))), redirect_stdout(output):
            shadow.main([])
        result = json.loads(output.getvalue())
        self.assertEqual('FULL', result['mode'])
        self.assertFalse(result['automated_test_selection'])

if __name__ == '__main__':
    unittest.main()
