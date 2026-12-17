import importlib.util
import unittest
from pathlib import Path

SCRIPT = Path(__file__).resolve().parents[1] / "diagnostico_f1_feed_oficial.py"
SPEC = importlib.util.spec_from_file_location("diagnostico_f1_feed_oficial", SCRIPT)
MODULE = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(MODULE)


class FeedOfficialTests(unittest.TestCase):
    def test_extracts_named_f1_api_key_candidate(self):
        html = '<script>window.env = {"NEXT_PUBLIC_GLOBAL_EVENTTRACKER_APIKEY":"public-key-example-12345"}</script>'
        found = MODULE.extract_embedded_api_keys(html)
        self.assertEqual(found[0], ("public-key-example-12345", "named_global"))

    def test_extracts_escaped_official_apigee_environment_key(self):
        html = r'NEXT_PUBLIC_GLOBAL_EVENTTRACKER_APIKEY\":\"public-key-abc_12345'
        found = MODULE.extract_embedded_api_keys(html)
        self.assertEqual(found[0], ("public-key-abc_12345", "named_global"))

    def test_returns_empty_candidates_when_no_embedded_api_key_exists(self):
        self.assertEqual(MODULE.extract_embedded_api_keys("<html>no key here</html>"), [])

    def test_parses_negative_and_positive_gmt_offsets(self):
        self.assertEqual(MODULE.parse_gmt_offset("-03:00").total_seconds(), -10800)
        self.assertEqual(MODULE.parse_gmt_offset("+05:30").total_seconds(), 19800)
        self.assertIsNone(MODULE.parse_gmt_offset("unknown"))

    def test_legacy_us_central_timezone_alias_is_supported(self):
        local, utc = MODULE.add_event_timezone("2027-10-22T12:30:00", "US/Central")
        self.assertEqual(local, "2027-10-22T12:30:00-05:00")
        self.assertEqual(utc, "2027-10-22T17:30:00Z")

    def test_iana_timezone_applies_daylight_saving_transitions(self):
        before_dst_end, before_utc = MODULE.add_event_timezone(
            "2027-04-02T12:30:00", "Australia/Melbourne"
        )
        after_dst_end, after_utc = MODULE.add_event_timezone(
            "2027-04-04T15:00:00", "Australia/Melbourne"
        )
        self.assertEqual(before_dst_end, "2027-04-02T12:30:00+11:00")
        self.assertEqual(before_utc, "2027-04-02T01:30:00Z")
        self.assertEqual(after_dst_end, "2027-04-04T15:00:00+10:00")
        self.assertEqual(after_utc, "2027-04-04T05:00:00Z")

    def test_official_2027_page_order_matches_calendar_rounds(self):
        self.assertEqual(MODULE.GP_SLUGS_2027[13:16], ["italy", "spain", "azerbaijan"])

    def test_extracts_circuit_and_schedule_rows(self):
        payload = {"Data": {"Value": [{"MeetingNumber": 1, "MeetingSessions": []}]}}
        self.assertEqual(len(MODULE.rows_from_feed(payload)), 1)

    def test_compares_matching_session_start_times(self):
        circuits = [{
            "MeetingNumber": 1,
            "MeetingName": "Australian Grand Prix",
            "MeetingSessions": [{
                "sessionName": "Qualifying",
                "sessionStartDateIso8601": "2027-04-03T05:00:00Z",
                "sessionEndDateIso8601": "2027-04-03T06:00:00Z",
            }],
        }]
        schedule = [{
            "Season": "2027",
            "MeetingNumber": 1,
            "SessionName": "Qualifying",
            "SessionStartDateISO8601": "2027-04-03T05:00:00+00:00",
            "SessionEndDateISO8601": "2027-04-03T06:00:00+00:00",
        }]
        comparisons, meetings = MODULE.compare_feeds(circuits, schedule, 2027)
        self.assertEqual(len(meetings), 1)
        self.assertEqual(comparisons[0]["checks"][0]["status"], "same_start")

    def test_detects_time_mismatch(self):
        circuits = [{
            "MeetingNumber": 1,
            "MeetingSessions": [{
                "sessionName": "Race",
                "sessionStartDateIso8601": "2027-04-04T05:00:00Z",
            }],
        }]
        schedule = [{
            "Season": "2027", "MeetingNumber": 1, "SessionName": "Race",
            "SessionStartDateISO8601": "2027-04-04T06:00:00Z",
        }]
        comparisons, _ = MODULE.compare_feeds(circuits, schedule, 2027)
        self.assertEqual(comparisons[0]["checks"][0]["status"], "start_mismatch")

    def test_ignores_other_seasons(self):
        rows = [
            {"Season": "2026", "MeetingNumber": 1, "SessionName": "Race",
             "SessionStartDateISO8601": "2026-03-01T15:00:00Z"},
            {"Season": "2027", "MeetingNumber": 1, "SessionName": "Race",
             "SessionStartDateISO8601": "2027-04-04T15:00:00Z"},
        ]
        result = MODULE.schedule_sessions(rows, 2027)
        self.assertEqual(list(result), [1])
        self.assertEqual(result[1]["race"]["raw_start"], "2027-04-04T15:00:00Z")

    def test_rejects_timezone_less_timestamp(self):
        self.assertIsNone(MODULE.parse_iso("2027-04-04T15:00:00"))

    def test_accepts_timezone_offsets_as_same_instant(self):
        a = MODULE.parse_iso("2027-04-04T15:00:00Z")
        b = MODULE.parse_iso("2027-04-04T17:00:00+02:00")
        self.assertEqual(a, b)


    def test_extracts_visible_official_schedule_rows(self):
        html = (
            "<html><body><h2>Schedule</h2>"
            "<p>05 Nov Practice 1 14:30 - 15:30</p>"
            "<p>06 Nov Sprint 14:00 - 15:00</p>"
            "<p>07 Nov Race 17:00</p>"
            "<script>08 Nov Race 00:00</script>"
            "</body></html>"
        )
        sessions = MODULE.extract_page_sessions(html)
        self.assertEqual(len(sessions), 3)
        self.assertEqual(sessions[0]["key"], "fp1")
        self.assertEqual(sessions[1]["key"], "sprint")
        self.assertEqual(sessions[2]["start_time"], "17:00")


    def test_matches_feeds_by_meeting_id_before_round_number(self):
        circuits = [{
            "MeetingId": 9001,
            "MeetingNumber": 17,
            "MeetingName": "Singapore Grand Prix",
            "MeetingSessions": [{
                "sessionName": "Race",
                "sessionStartDateIso8601": "2026-10-11T12:00:00Z",
            }],
        }]
        schedule = [{
            "MeetingId": 9001,
            "MeetingNumber": 16,
            "MeetingName": "Singapore Grand Prix",
            "Season": "2026",
            "SessionName": "Race",
            "SessionStartDateISO8601": "2026-10-11T12:00:00+00:00",
        }]
        comparisons, _ = MODULE.compare_feeds(circuits, schedule, 2026)
        self.assertEqual(comparisons[0]["matched_circuit_meeting_number"], 17)
        self.assertEqual(comparisons[0]["checks"][0]["status"], "same_start")

    def test_extracts_september_with_three_or_four_letter_month(self):
        html = (
            "<html><body>"
            "<p>03 Sep Practice 1 12:30 - 13:30</p>"
            "<p>10 Sept Qualifying 14:00 - 15:00</p>"
            "<p>24 Sept Race 15:00</p>"
            "</body></html>"
        )
        sessions = MODULE.extract_page_sessions(html)
        self.assertEqual(len(sessions), 3)
        self.assertEqual([item["date"] for item in sessions], ["03 Sep", "10 Sept", "24 Sept"])
        self.assertEqual([item["key"] for item in sessions], ["fp1", "qualifying", "race"])


if __name__ == "__main__":
    unittest.main()
