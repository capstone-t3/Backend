import unittest
from dummy_worker import DummyAnalyzer


def batch(sequence, start, duration=1000, session='a', subject='S2'):
    return dict(sequence=sequence, startOffsetMs=start, durationMs=duration,
                sessionId=session, subjectId=subject)


class DummyAnalyzerTests(unittest.TestCase):
    def test_explicit_observation_binding_is_forwarded_without_replacing_source_id(self):
        analyzer = DummyAnalyzer()
        result, = analyzer.accept({**batch(0, 0, 10000), 'observationSessionId': 42})
        self.assertEqual(42, result['observationSessionId'])
        self.assertEqual('a', result['sessionId'])
        self.assertTrue(result['isDummy'])

    def test_binding_is_not_inferred_and_cannot_change_within_run(self):
        analyzer = DummyAnalyzer()
        result, = analyzer.accept(batch(0, 0, 10000, session='42'))
        self.assertNotIn('observationSessionId', result)
        with self.assertRaises(ValueError):
            analyzer.accept({**batch(1, 10000, session='42'), 'observationSessionId': 42})

    def test_invalid_binding_is_rejected(self):
        for value in (0, -1, True, '42'):
            with self.assertRaises(ValueError):
                DummyAnalyzer().accept({**batch(0, 0), 'observationSessionId': value})

    def test_batch_durations(self):
        for duration in (1000, 500, 250):
            analyzer = DummyAnalyzer()
            for i in range(10000 // duration - 1):
                self.assertEqual([], analyzer.accept(batch(i, i * duration, duration)))
            i = 10000 // duration - 1
            result, = analyzer.accept(batch(i, i * duration, duration))
            self.assertEqual((0, 10000, True, 'DUMMY_TEST'),
                             (result['startOffsetMs'], result['endOffsetMs'],
                              result['isDummy'], result['state']))

    def test_sessions_and_subjects_are_separate(self):
        analyzer = DummyAnalyzer()
        for i in range(10):
            for session, subject in [('a', 'S2'), ('b', 'S2'), ('a', 'S3')]:
                results = analyzer.accept(batch(i, i * 1000, session=session, subject=subject))
                self.assertEqual(int(i == 9), len(results))
                if results:
                    self.assertEqual((session, subject),
                                     (results[0]['sessionId'], results[0]['subjectId']))

    def test_duplicate_and_late_do_not_count(self):
        analyzer = DummyAnalyzer()
        for i in range(9):
            self.assertEqual([], analyzer.accept(batch(i, i * 1000)))
            self.assertEqual([], analyzer.accept(batch(i, i * 1000)))
        self.assertEqual([], analyzer.accept(batch(0, 0)))
        self.assertEqual(1, len(analyzer.accept(batch(9, 9000))))

    def test_gap_resets_incomplete_window(self):
        for next_sequence, next_start in [(6, 6000), (5, 6000), (6, 5000)]:
            analyzer = DummyAnalyzer()
            for i in range(5):
                analyzer.accept(batch(i, i * 1000))
            for i in range(9):
                self.assertEqual([], analyzer.accept(batch(next_sequence + i, next_start + i * 1000)))
            result, = analyzer.accept(batch(next_sequence + 9, next_start + 9000))
            self.assertEqual(next_start, result['startOffsetMs'])

    def test_remainder_and_stable_id(self):
        def run():
            analyzer = DummyAnalyzer()
            first, = analyzer.accept(batch(0, 0, 10500))
            second, = analyzer.accept(batch(1, 10500, 9500))
            self.assertEqual((10000, 20000), (second['startOffsetMs'], second['endOffsetMs']))
            return first['resultId']
        self.assertEqual(run(), run())

    def test_overlap_is_discarded(self):
        analyzer = DummyAnalyzer()
        analyzer.accept(batch(0, 0, 5000))
        self.assertEqual([], analyzer.accept(batch(1, 4000, 2000)))
        result, = analyzer.accept(batch(2, 6000, 10000))
        self.assertEqual(6000, result['startOffsetMs'])


if __name__ == '__main__':
    unittest.main()
