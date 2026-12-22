"""Unit tests for design/check_native_tokens.py Kotlin constructor scanning."""
import sys
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import check_native_tokens as checker  # noqa: E402


class ExtractConstructorBodyTest(unittest.TestCase):
    def test_handles_nested_calls_strings_and_comments(self):
        src = '''
        data class Sample(
            val a: Dp = Dp(8f), // closing ) in line comment
            val note: String = "paren ) and escaped \\" quote",
            /* outer /* inner ) */ ) still in comment */
            val b: Dp = 24.dp,
        )
        '''
        body = checker.extract_constructor_body(src, 'Sample')
        self.assertIn('val b: Dp = 24.dp', body)

    def test_handles_char_literals_with_quotes_and_parens(self):
        src = """
        data class Sample(
            val doubleQuote: Char = '"',
            val singleQuote: Char = '\\'',
            val closeParen: Char = ')',
            val backslash: Char = '\\\\',
            val x: Dp = 12.dp,
        )
        """
        body = checker.extract_constructor_body(src, 'Sample')
        self.assertIn('val x: Dp = 12.dp', body)

    def test_handles_raw_strings_with_parens_and_trailing_quotes(self):
        src = '''
        data class Sample(
            val s1: String = """hello ) world""",
            val s2: String = """say "hi" )""",
            val s3: String = """trailing quote"""",
            val s4: String = """trailing backslash \\""",
            val s5: String = """// not a comment )""",
            val x: Dp = 16.dp,
        )
        '''
        body = checker.extract_constructor_body(src, 'Sample')
        self.assertIn('val x: Dp = 16.dp', body)

    def test_handles_unclosed_delimiters_explicitly(self):
        cases = [
            ('data class Sample(val a: String = """unterminated)', 'Unclosed raw string'),
            ('data class Sample(val a: String = "unterminated)', 'Unclosed string literal'),
            ("data class Sample(val a: Char = 'x)", 'Unclosed char literal'),
            ('data class Sample(/* unclosed comment )', 'Unclosed block comment'),
            ('data class Sample(val a: Dp = 4.dp', 'Unclosed constructor'),
        ]
        for src, expected in cases:
            with self.subTest(expected=expected):
                with self.assertRaisesRegex(ValueError, expected):
                    checker.extract_constructor_body(src, 'Sample')


if __name__ == '__main__':
    unittest.main()
