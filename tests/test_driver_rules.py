# Auto-driver rules (KYVREN Sistema Dual, Fase 1): the shipped table parses and
# every row carries its evidence, matching is by title and build (a build row
# wins over the title's * row), and a broken table is refused with the line
# named instead of a rule silently dropped.
import unittest

from porter import driver_rules


class ShippedTableTest(unittest.TestCase):
    def test_table_is_valid_and_seeded_from_profile_rows(self):
        rules = driver_rules.load()
        self.assertEqual(len(rules), 29)
        for rule in rules:
            self.assertEqual(rule.driver, 'turnip')
            self.assertEqual(rule.gpu, 'adreno')
            self.assertIn('vulkan_driver turnip', rule.reason)

    def test_seeded_titles_match_and_others_do_not(self):
        self.assertIsNotNone(driver_rules.rule_for('010015100B514000'))   # Super Mario Bros. Wonder
        self.assertIsNotNone(driver_rules.rule_for('0100f2c0115b6000'))   # Tears of the Kingdom, lowercase
        self.assertIsNone(driver_rules.rule_for('0100000000000000'))

    def test_env_row_is_the_apps_request(self):
        rule = driver_rules.rule_for('010015100B514000')
        self.assertEqual(driver_rules.env_row(rule), 'NX2A_DRIVER_AUTO=turnip')


class MatchTest(unittest.TestCase):
    RULES = driver_rules.parse(
        '0100000000000001\t*\tturnip\tadreno\ttitle row evidence\n'
        '0100000000000001\t0123456789abcdef\tturnip\tadreno\tbuild row evidence\n'
        '0100000000000002\tfedcba9876543210\tturnip\tadreno\tother build evidence\n'
    )

    def test_build_row_wins_over_title_row(self):
        rule = driver_rules.rule_for('0100000000000001', '0123456789abcdef' + '0' * 16, self.RULES)
        self.assertEqual(rule.reason, 'build row evidence')

    def test_title_row_covers_other_builds(self):
        rule = driver_rules.rule_for('0100000000000001', 'aaaa' * 8, self.RULES)
        self.assertEqual(rule.reason, 'title row evidence')
        self.assertIsNotNone(driver_rules.rule_for('0100000000000001', '', self.RULES))

    def test_build_only_rule_needs_its_build(self):
        self.assertIsNone(driver_rules.rule_for('0100000000000002', 'aaaa' * 8, self.RULES))
        self.assertIsNone(driver_rules.rule_for('0100000000000002', '', self.RULES))
        self.assertIsNotNone(driver_rules.rule_for('0100000000000002', 'FEDCBA9876543210' + '0' * 16, self.RULES))


class ParseTest(unittest.TestCase):
    def test_broken_rows_are_refused_with_the_line_named(self):
        for text in (
            '0100000000000001\t*\tturnip\tadreno\n',                       # no reason column
            '0100000000000001\t*\tturnip\tadreno\t\n',                     # empty reason
            'xyz\t*\tturnip\tadreno\tevidence\n',                          # bad title ID
            '0100000000000001\tzz\tturnip\tadreno\tevidence\n',            # bad build
            '0100000000000001\t*\tmali-driver\tadreno\tevidence\n',        # unknown driver
            '0100000000000001\t*\tturnip\tmali\tevidence\n',               # unknown gpu
            '0100000000000001\t*\tturnip\tadreno\tone\n'
            '0100000000000001\t*\tturnip\tadreno\ttwo\n',                  # duplicate
        ):
            with self.assertRaises(ValueError, msg=text):
                driver_rules.parse(text)


if __name__ == '__main__':
    unittest.main()
