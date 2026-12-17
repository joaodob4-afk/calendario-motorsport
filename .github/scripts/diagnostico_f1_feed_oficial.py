#!/usr/bin/env python3
"""Diagnostico não destrutivo dos feeds públicos oficiais da F1.

Não altera o calendário do aplicativo. Baixa os feeds públicos do F1 Fantasy,
compara as sessões em comum e registra evidências das páginas oficiais dos GPs.
"""
from __future__ import annotations

import argparse
import html
from html.parser import HTMLParser
import json
import re
import sys
import time
import unicodedata
from datetime import datetime, timedelta, timezone
from pathlib import Path
from urllib.error import HTTPError, URLError
from urllib.request import Request, urlopen
from urllib.parse import urljoin
from concurrent.futures import ThreadPoolExecutor
from zoneinfo import ZoneInfo, ZoneInfoNotFoundError

CIRCUITS_URL = "https://fantasy.formula1.com/feeds/circuit/configurations_en.json"
SCHEDULE_URL = "https://fantasy.formula1.com/feeds/schedule/raceday_en.json"
F1_PAGE = "https://www.formula1.com/en/racing/{year}/{slug}"

# Slugs da navegação oficial; usados apenas para verificar se as páginas respondem.
GP_SLUGS_2027 = [
    "bahrain", "saudi-arabia", "australia", "japan", "china", "miami",
    "canada", "monaco", "portugal", "austria", "great-britain", "belgium",
    "hungary", "italy", "spain", "azerbaijan", "turkey", "singapore",
    "united-states", "mexico", "brazil", "las-vegas", "qatar", "united-arab-emirates",
]

SESSION_ALIASES = {
    "practice 1": "fp1", "first practice": "fp1", "fp1": "fp1",
    "practice 2": "fp2", "second practice": "fp2", "fp2": "fp2",
    "practice 3": "fp3", "third practice": "fp3", "fp3": "fp3",
    "sprint qualifying": "sprint_qualifying", "sprint shootout": "sprint_qualifying",
    "sprint": "sprint", "qualifying": "qualifying", "race": "race",
    "grand prix": "race",
}
ISO_RE = re.compile(
    r"\b20\d{2}-\d{2}-\d{2}T\d{2}:\d{2}(?::\d{2}(?:\.\d+)?)?(?:Z|[+-]\d{2}:?\d{2})\b"
)
SESSION_WORDS = tuple(SESSION_ALIASES)
PAGE_SESSION_RE = re.compile(
    r"\b(\d{1,2}\s+(?:Jan|Feb|Mar|Apr|May|Jun|Jul|Aug|Sep(?:t)?|Oct|Nov|Dec))\s+"
    r"(Practice 1|Practice 2|Practice 3|Sprint Qualifying|Sprint Shootout|Sprint|Qualifying|Race)\s+"
    r"(\d{1,2}:\d{2})(?:\s*-\s*(\d{1,2}:\d{2}))?\b",
    re.IGNORECASE,
)


class _VisibleText(HTMLParser):
    def __init__(self):
        super().__init__(convert_charrefs=True)
        self.parts = []
        self.hidden_depth = 0

    def handle_starttag(self, tag, attrs):
        if tag.lower() in ("script", "style", "noscript"):
            self.hidden_depth += 1

    def handle_endtag(self, tag):
        if tag.lower() in ("script", "style", "noscript") and self.hidden_depth:
            self.hidden_depth -= 1

    def handle_data(self, data):
        if not self.hidden_depth and data.strip():
            self.parts.append(data.strip())


def extract_page_sessions(body):
    parser = _VisibleText()
    parser.feed(body)
    visible = " ".join(" ".join(parser.parts).split())
    found = []
    seen = set()
    for match in PAGE_SESSION_RE.finditer(visible):
        date, name, start, end = match.groups()
        key = (date, session_key(name), start, end)
        if key in seen:
            continue
        seen.add(key)
        found.append({
            "date": date,
            "name": name,
            "key": session_key(name),
            "start_time": start,
            "end_time": end,
        })
    return found


def get_path(obj, *paths):
    for path in paths:
        value = obj
        for key in path.split("."):
            if not isinstance(value, dict) or key not in value:
                value = None
                break
            value = value[key]
        if value is not None:
            return value
    return None


def rows_from_feed(payload):
    rows = get_path(payload, "Data.Value", "data.Data.Value", "data.data.Data.Value")
    if not isinstance(rows, list):
        raise ValueError("Estrutura inesperada: não encontrei Data.Value como lista")
    return rows


def normalize_text(value):
    value = unicodedata.normalize("NFKD", str(value or "").casefold())
    return " ".join("".join(c for c in value if not unicodedata.combining(c)).split())


def session_key(value):
    text = normalize_text(value)
    return SESSION_ALIASES.get(text, text.replace(" ", "_"))


def parse_iso(value):
    if not isinstance(value, str) or not value.strip():
        return None
    candidate = value.strip().replace("Z", "+00:00")
    try:
        parsed = datetime.fromisoformat(candidate)
        if parsed.tzinfo is None:
            return None
        return parsed
    except ValueError:
        return None


def meeting_number(row):
    value = get_path(row, "MeetingNumber", "meetingNumber", "MeetingNo")
    try:
        return int(value)
    except (TypeError, ValueError):
        return None


def circuit_sessions(row):
    sessions = get_path(row, "MeetingSessions", "meetingSessions")
    result = {}
    if not isinstance(sessions, list):
        return result
    for session in sessions:
        if not isinstance(session, dict):
            continue
        name = get_path(session, "sessionName", "SessionName", "name")
        start = get_path(
            session, "sessionStartDateIso8601", "SessionStartDateISO8601",
            "SessionStartDate", "startDate", "start"
        )
        end = get_path(
            session, "sessionEndDateIso8601", "SessionEndDateISO8601",
            "SessionEndDate", "endDate", "end"
        )
        key = session_key(name)
        if name:
            result[key] = {
                "name": str(name),
                "start": parse_iso(start),
                "end": parse_iso(end),
                "raw_start": start,
                "raw_end": end,
            }
    return result


def schedule_sessions(rows, year):
    result = {}
    for row in rows:
        if not isinstance(row, dict):
            continue
        season = get_path(row, "Season", "season", "Year", "year")
        if str(season or "") != str(year):
            continue
        number = meeting_number(row)
        name = get_path(row, "SessionName", "sessionName", "name")
        if number is None or not name:
            continue
        start = get_path(
            row, "SessionStartDateISO8601", "SessionStartDateIso8601",
            "SessionStartDate", "sessionStartDate", "StartDate"
        )
        end = get_path(
            row, "SessionEndDateISO8601", "SessionEndDateIso8601",
            "SessionEndDate", "sessionEndDate", "EndDate"
        )
        meeting = result.setdefault(number, {
            "__meeting__": {
                "meeting_id": get_path(row, "MeetingId", "meetingId"),
                "meeting_name": get_path(row, "MeetingName", "MeetingOfficialName", "EventName"),
                "circuit_name": get_path(row, "CircuitOfficialName", "CircuitShortName"),
            }
        })
        meeting[session_key(name)] = {
            "name": str(name), "start": parse_iso(start), "end": parse_iso(end),
            "raw_start": start, "raw_end": end,
        }
    return result


def fetch_json(url):
    request = Request(url, headers={
        "User-Agent": "CalendarioMotorsport-F1-Feed-Diagnostic/1.0",
        "Accept": "application/json",
    })
    with urlopen(request, timeout=25) as response:
        raw = response.read()
        charset = response.headers.get_content_charset() or "utf-8"
        return json.loads(raw.decode(charset)), response.status


def extract_embedded_api_keys(body):
    """Extrai candidatos sem registrá-los ou exibi-los."""
    patterns = (
        ("named_global", r'NEXT_PUBLIC_GLOBAL_EVENTTRACKER_APIKEY\\":\\"([A-Za-z0-9\-_]+)'),
        ("named_global", r"NEXT_PUBLIC_GLOBAL_EVENTTRACKER_APIKEY\s*[:=]\s*[\"']([^\"']+)[\"']"),
        ("named_global", r"[\"']NEXT_PUBLIC_GLOBAL_EVENTTRACKER_APIKEY[\"']\s*:\s*[\"']([^\"']+)[\"']"),
        ("api_key_property", r"[\"']apiKey[\"']\s*:\s*[\"']([^\"']+)[\"']"),
        ("api_key_assignment", r"\bapiKey\s*[:=]\s*[\"']([^\"']+)[\"']"),
        ("apikey_property", r"[\"']apikey[\"']\s*:\s*[\"']([^\"']+)[\"']"),
    )
    found = []
    for kind, pattern in patterns:
        for match in re.finditer(pattern, body, re.IGNORECASE):
            value = match.group(1)
            if len(value) >= 12 and value not in [item[0] for item in found]:
                found.append((value, kind))
    return found


def _fetch_html(url):
    request = Request(url, headers={
        "User-Agent": "Mozilla/5.0 (compatible; CalendarioMotorsport-F1-Diagnostic/1.0)",
        "Accept": "text/html,application/xhtml+xml",
    })
    with urlopen(request, timeout=15) as response:
        return response.read().decode("utf-8", errors="replace")


def discover_site_api_keys(year):
    """Procura candidatos no SSR e nos bundles, priorizando a chave pública do F1."""
    page_urls = [
        "https://www.formula1.com/en/results/2026/races",
        "https://www.formula1.com/en/results/2026/awards/driver-of-the-day",
        F1_PAGE.format(year=year, slug="brazil"),
    ]
    sources = []
    script_urls = []
    for page_url in page_urls:
        try:
            body = _fetch_html(page_url)
            sources.append((page_url, body))
            for src in re.findall(r'<script\b[^>]*\bsrc=["\']([^"\']+)["\']', body, re.IGNORECASE):
                full_url = urljoin(page_url, html.unescape(src))
                if full_url not in script_urls:
                    script_urls.append(full_url)
        except (HTTPError, URLError, TimeoutError, OSError):
            continue

    def inspect_script(url):
        try:
            request = Request(url, headers={
                "User-Agent": "Mozilla/5.0 (compatible; CalendarioMotorsport-F1-Diagnostic/1.0)",
                "Accept": "application/javascript,*/*",
            })
            with urlopen(request, timeout=10) as response:
                body = response.read().decode("utf-8", errors="replace")
            return url, body
        except (HTTPError, URLError, TimeoutError, OSError):
            return url, ""

    with ThreadPoolExecutor(max_workers=8) as pool:
        sources.extend(pool.map(inspect_script, script_urls[:24]))

    candidates = []
    for source, body in sources:
        for value, kind in extract_embedded_api_keys(body):
            if value not in [item["value"] for item in candidates]:
                candidates.append({"value": value, "kind": kind, "source": source})
    candidates.sort(key=lambda item: 0 if item["kind"] == "named_global" else 1)
    return candidates[:8], {
        "key_candidates_found": len(candidates),
        "key_source_types": sorted({item["kind"] for item in candidates}),
        "scripts_discovered": len(script_urls),
        "scripts_checked": min(len(script_urls), 24),
        "pages_checked": len(page_urls),
    }


def probe_editorial_events_api(year, api_key):
    """Consulta metadados oficiais da temporada, incluindo GMT offset por etapa."""
    url = f"https://api.formula1.com/v1/editorial-eventlisting/events?season={year}"
    request = Request(url, headers={
        "User-Agent": "Mozilla/5.0 (compatible; CalendarioMotorsport-F1-Diagnostic/1.0)",
        "Accept": "application/json",
        "apikey": api_key,
        "locale": "en",
    })
    try:
        with urlopen(request, timeout=20) as response:
            payload = json.loads(response.read().decode("utf-8", errors="replace"))
            raw_events = payload.get("events", []) if isinstance(payload, dict) else []
            events = []
            for event in raw_events:
                if not isinstance(event, dict):
                    continue
                events.append({
                    "meeting_key": str(event.get("meetingKey") or ""),
                    "meeting_name": event.get("meetingName"),
                    "meeting_location": event.get("meetingLocation"),
                    "country_code": event.get("meetingCountryCode"),
                    "circuit": event.get("circuitShortName"),
                    "circuit_official_name": event.get("circuitOfficialName"),
                    "gmt_offset": event.get("gmtOffset"),
                    "meeting_timezone": event.get("meetingTimezone"),
                    "meeting_start": event.get("meetingStartDate"),
                    "is_test_event": event.get("isTestEvent"),
                    "time_fields": {
                        key: value for key, value in event.items()
                        if any(token in key.casefold() for token in ("time", "offset", "zone"))
                    },
                })
            brazil = [
                event for event in events
                if "brazil" in str(event.get("meeting_name") or "").casefold()
                or "sao paulo" in str(event.get("meeting_location") or "").casefold()
                or str(event.get("country_code") or "").casefold() == "bra"
            ]
            return {
                "status": response.status,
                "season": payload.get("seasonFromEventListing"),
                "event_count": len(events),
                "events": events,
                "brazil_events": brazil,
            }
    except HTTPError as exc:
        detail = exc.read(300).decode("utf-8", errors="replace")
        return {"status": exc.code, "error": detail[:200]}
    except (URLError, TimeoutError, OSError, ValueError) as exc:
        return {"status": None, "error": type(exc).__name__}


def parse_gmt_offset(value):
    """Parse F1's ±HH:MM or ±HH:MM:SS event offset."""
    match = re.fullmatch(r"([+-])?(\d{1,2}):(\d{2})(?::(\d{2}))?", str(value or "").strip())
    if not match:
        return None
    sign = -1 if match.group(1) == "-" else 1
    hours, minutes, seconds = int(match.group(2)), int(match.group(3)), int(match.group(4) or 0)
    return sign * timedelta(hours=hours, minutes=minutes, seconds=seconds)


TIMEZONE_ALIASES = {
    "US/Central": "America/Chicago",
}


def get_event_zone(timezone_id):
    return ZoneInfo(TIMEZONE_ALIASES.get(timezone_id, timezone_id))


def add_event_timezone(value, timezone_id):
    """Converte o horário local do circuito usando a zona IANA e regras de DST."""
    if not isinstance(value, str) or not isinstance(timezone_id, str) or not timezone_id:
        return None, None
    try:
        zone = get_event_zone(timezone_id)
        parsed = datetime.fromisoformat(value.strip().replace("Z", "+00:00"))
    except (ValueError, ZoneInfoNotFoundError):
        return None, None
    local = parsed.replace(tzinfo=zone) if parsed.tzinfo is None else parsed.astimezone(zone)
    return local.isoformat(), local.astimezone(timezone.utc).isoformat().replace("+00:00", "Z")


def probe_all_race_assemblies(year, api_key, events_payload):
    """Consulta as 24 páginas JSON e associa cada sessão ao GMT offset do evento."""
    events = events_payload.get("events", []) if isinstance(events_payload, dict) else []
    by_key = {str(item.get("meeting_key")): item for item in events if item.get("meeting_key")}

    def inspect_meeting(slug):
        result = probe_race_assembly_api(year, slug, api_key)
        if result.get("status") != 200:
            return {"slug": slug, "status": result.get("status"), "error": result.get("error")}
        event = by_key.get(str(result.get("fom_race_id")), {})
        offset = event.get("gmt_offset")
        timezone_id = event.get("meeting_timezone") or event.get("time_fields", {}).get("meetingTimezone")
        sessions = []
        for session in result.get("sessions", []):
            start_local, start_utc = add_event_timezone(session.get("start"), timezone_id)
            end_local, end_utc = add_event_timezone(session.get("end"), timezone_id)
            sessions.append({
                **session,
                "start_with_timezone": start_local,
                "end_with_timezone": end_local,
                "start_utc": start_utc,
                "end_utc": end_utc,
            })
        return {
            "slug": slug,
            "status": result.get("status"),
            "meeting_id": result.get("fom_race_id"),
            "meeting_name": result.get("meeting_name"),
            "gmt_offset": offset,
            "meeting_timezone": timezone_id,
            "event_metadata_matched": bool(event),
            "timezone_id_matched": bool(timezone_id),
            "session_count": len(sessions),
            "sessions": sessions,
        }

    with ThreadPoolExecutor(max_workers=4) as pool:
        meetings = list(pool.map(inspect_meeting, GP_SLUGS_2027))
    return {
        "meeting_count": len(meetings),
        "http_ok": sum(item.get("status") == 200 for item in meetings),
        "event_metadata_matched": sum(item.get("event_metadata_matched", False) for item in meetings),
        "timezone_id_matched": sum(item.get("timezone_id_matched", False) for item in meetings),
        "sessions_total": sum(item.get("session_count", 0) for item in meetings),
        "meetings_with_five_sessions": sum(item.get("session_count") == 5 for item in meetings),
        "meetings": meetings,
    }




def probe_race_assembly_api(year, slug, api_key, meeting=None):
    """Consulta o JSON interno da F1; nunca grava nem imprime a chave."""
    if meeting is not None:
        url = f"https://api.formula1.com/v1/editorial-assemblies/races?meeting={meeting}"
    else:
        url = (
            "https://api.formula1.com/v1/editorial-assemblies/races"
            f"?season={year}&identifier={slug}"
        )
    request = Request(url, headers={
        "User-Agent": "Mozilla/5.0 (compatible; CalendarioMotorsport-F1-Diagnostic/1.0)",
        "Accept": "application/json",
        "apikey": api_key,
        "locale": "en",
    })
    try:
        with urlopen(request, timeout=20) as response:
            payload = json.loads(response.read().decode("utf-8", errors="replace"))
            race = payload.get("race", {}) if isinstance(payload, dict) else {}
            sessions = race.get("meetingSessions", []) if isinstance(race, dict) else []
            return {
                "status": response.status,
                "season": payload.get("season"),
                "identifier": payload.get("identifier"),
                "fom_race_id": payload.get("fomRaceId"),
                "meeting_name": race.get("meetingOfficialName"),
                "time_fields": {
                    key: value for key, value in {**payload, **race}.items()
                    if any(token in key.casefold() for token in ("time", "offset", "zone"))
                },
                "sessions": [
                    {
                        "session": item.get("session"),
                        "name": item.get("description") or item.get("shortName"),
                        "start": item.get("startTime"),
                        "end": item.get("endTime"),
                    }
                    for item in sessions if isinstance(item, dict)
                ],
            }
    except HTTPError as exc:
        detail = exc.read(300).decode("utf-8", errors="replace")
        return {"status": exc.code, "error": detail[:200]}
    except (URLError, TimeoutError, OSError, ValueError) as exc:
        return {"status": None, "error": type(exc).__name__}




def _fetch_html(url):
    request = Request(url, headers={
        "User-Agent": "Mozilla/5.0 (compatible; CalendarioMotorsport-F1-Diagnostic/1.0)",
        "Accept": "text/html,application/xhtml+xml",
    })
    with urlopen(request, timeout=15) as response:
        return response.read().decode("utf-8", errors="replace")


def discover_site_api_key(year):
    """Procura a chave pública apenas em HTML e bundles carregados pelo próprio site."""
    page_urls = [
        "https://www.formula1.com/en/results/2026/races",
        F1_PAGE.format(year=year, slug="brazil"),
    ]
    bodies = []
    script_urls = []
    for page_url in page_urls:
        try:
            body = _fetch_html(page_url)
            bodies.append((page_url, body))
            for src in re.findall(r'<script\b[^>]*\bsrc=["\']([^"\']+)["\']', body, re.IGNORECASE):
                full_url = urljoin(page_url, html.unescape(src))
                if full_url not in script_urls:
                    script_urls.append(full_url)
            key = extract_embedded_api_key(body)
            if key:
                return key, {"key_found": True, "key_source": "page_html", "scripts_discovered": len(script_urls), "scripts_checked": 0}
        except (HTTPError, URLError, TimeoutError, OSError):
            continue

    def inspect_script(url):
        try:
            request = Request(url, headers={
                "User-Agent": "Mozilla/5.0 (compatible; CalendarioMotorsport-F1-Diagnostic/1.0)",
                "Accept": "application/javascript,*/*",
            })
            with urlopen(request, timeout=10) as response:
                body = response.read().decode("utf-8", errors="replace")
            key = extract_embedded_api_key(body)
            return url, key
        except (HTTPError, URLError, TimeoutError, OSError):
            return url, None

    checked = 0
    with ThreadPoolExecutor(max_workers=8) as pool:
        for url, key in pool.map(inspect_script, script_urls[:24]):
            checked += 1
            if key:
                return key, {
                    "key_found": True,
                    "key_source": "javascript_bundle",
                    "scripts_discovered": len(script_urls),
                    "scripts_checked": checked,
                }
    return None, {
        "key_found": False,
        "key_source": None,
        "scripts_discovered": len(script_urls),
        "scripts_checked": checked,
        "page_html_checked": len(bodies),
    }


def fetch_page_probe(url):
    request = Request(url, headers={
        "User-Agent": "Mozilla/5.0 (compatible; CalendarioMotorsport-F1-Diagnostic/1.0)",
        "Accept": "text/html,application/xhtml+xml",
    })
    try:
        with urlopen(request, timeout=20) as response:
            body = response.read().decode("utf-8", errors="replace")
            lowered = normalize_text(html.unescape(body))
            sessions = [word for word in SESSION_WORDS if word in lowered]
            timestamps = sorted(set(ISO_RE.findall(body)))
            visible_sessions = extract_page_sessions(body)
            title_match = re.search(r"<title[^>]*>(.*?)</title>", body, re.IGNORECASE | re.DOTALL)
            page_title = re.sub(r"\s+", " ", html.unescape(title_match.group(1))).strip() if title_match else ""
            return {
                "status": response.status,
                "bytes": len(body),
                "page_title": page_title,
                "session_labels_found": sessions,
                "parsed_schedule_sessions": visible_sessions,
                "iso_timestamps_found": timestamps,
                "url": url,
            }
    except (HTTPError, URLError, TimeoutError, OSError) as exc:
        return {"status": None, "error": str(exc), "url": url}


def compare_feeds(circuit_rows, schedule_rows, year):
    circuit_by_number = {}
    circuit_by_id = {}
    circuit_by_name = {}
    for row in circuit_rows:
        number = meeting_number(row)
        if number is not None:
            circuit_by_number[number] = row
        meeting_id = get_path(row, "MeetingId", "meetingId")
        if meeting_id is not None:
            circuit_by_id[str(meeting_id)] = row
        name = get_path(row, "MeetingName", "MeetingOfficialName", "EventName")
        if name:
            circuit_by_name[normalize_text(name)] = row

    schedule_by_number = schedule_sessions(schedule_rows, year)
    comparisons = []
    for number, scheduled in sorted(schedule_by_number.items()):
        metadata = scheduled.get("__meeting__", {})
        meeting_id = metadata.get("meeting_id")
        meeting_name = metadata.get("meeting_name")
        circuit = circuit_by_id.get(str(meeting_id)) if meeting_id is not None else None
        if circuit is None and meeting_name:
            circuit = circuit_by_name.get(normalize_text(meeting_name))
        # O número da rodada é o último recurso: algumas versões dos feeds
        # publicam ordens/numerações diferentes entre os dois arquivos.
        if circuit is None:
            circuit = circuit_by_number.get(number)
        if not circuit:
            comparisons.append({
                "meeting_number": number, "meeting_name": meeting_name,
                "status": "missing_from_circuit_feed",
                "schedule_sessions": sorted(key for key in scheduled if key != "__meeting__"),
            })
            continue
        matched_number = meeting_number(circuit)
        detailed = circuit_sessions(circuit)
        checks = []
        for key, session in sorted(scheduled.items()):
            if key == "__meeting__":
                continue
            other = detailed.get(key)
            if other is None:
                checks.append({"session": key, "status": "missing_from_circuit_feed"})
            elif session["start"] and other["start"]:
                checks.append({
                    "session": key,
                    "status": "same_start" if session["start"] == other["start"] else "start_mismatch",
                    "schedule_start": session["raw_start"],
                    "circuit_start": other["raw_start"],
                })
            else:
                checks.append({"session": key, "status": "timestamp_missing",
                               "schedule_start": session["raw_start"],
                               "circuit_start": other["raw_start"]})
        comparisons.append({
            "meeting_number": number,
            "matched_circuit_meeting_number": matched_number,
            "meeting_name": get_path(circuit, "MeetingName", "MeetingOfficialName"),
            "circuit": get_path(circuit, "CircuitOfficialName", "CircuitShortName"),
            "checks": checks,
        })
    return comparisons, schedule_by_number


def build_report(year, control_year, circuit_payload, schedule_payload, pages_enabled):
    circuit_rows = rows_from_feed(circuit_payload)
    schedule_rows = rows_from_feed(schedule_payload)
    seasons = sorted({
        str(get_path(row, "Season", "season", "Year", "year"))
        for row in schedule_rows
        if get_path(row, "Season", "season", "Year", "year") is not None
    })
    comparisons, target_schedule = compare_feeds(circuit_rows, schedule_rows, year)
    control_comparisons, control_schedule = compare_feeds(circuit_rows, schedule_rows, control_year)

    race_assembly_probe = {"status": "not_checked"}
    if pages_enabled and year == 2027:
        candidates, key_discovery = discover_site_api_keys(year)
        control_probe = {"status": "no_candidate_key"}
        selected_key = None
        for candidate in candidates:
            attempt = probe_race_assembly_api(2026, "brazil", candidate["value"], meeting=1299)
            if attempt.get("status") == 200:
                control_probe = attempt
                selected_key = candidate["value"]
                key_discovery["working_key_kind"] = candidate["kind"]
                break
            control_probe = attempt
        if selected_key:
            target_probe = probe_race_assembly_api(year, "brazil", selected_key)
            target_events = probe_editorial_events_api(year, selected_key)
            control_events = probe_editorial_events_api(2026, selected_key)
            all_meetings = probe_all_race_assemblies(year, selected_key, target_events)
        else:
            target_probe = {"status": "not_tested_without_valid_control_key"}
            target_events = {"status": "not_tested_without_valid_control_key"}
            control_events = {"status": "not_tested_without_valid_control_key"}
            all_meetings = {"meeting_count": 0, "http_ok": 0, "meetings": []}
        race_assembly_probe = {
            "control_2026": control_probe,
            "target_2027": target_probe,
            "control_editorial_events_2026": control_events,
            "target_editorial_events_2027": target_events,
            "all_2027_meetings": all_meetings,
            "key_discovery": key_discovery,
        }

    pages = []
    if pages_enabled and year == 2027:
        for index, slug in enumerate(GP_SLUGS_2027, start=1):
            page = fetch_page_probe(F1_PAGE.format(year=year, slug=slug))
            page["meeting_number"] = index
            page["slug"] = slug
            pages.append(page)

    race_assembly_probe["page_time_validation"] = compare_api_sessions_to_pages(
        race_assembly_probe, pages, year
    )
    all_checks = [check for item in comparisons for check in item.get("checks", [])]
    control_checks = [check for item in control_comparisons for check in item.get("checks", [])]
    parsed_page_sessions = sum(len(p.get("parsed_schedule_sessions", [])) for p in pages)
    summary = {
        "target_year": year,
        "control_year": control_year,
        "feed_seasons_found": seasons,
        "circuit_feed_rows": len(circuit_rows),
        "schedule_feed_rows": len(schedule_rows),
        "target_year_schedule_meetings": len(target_schedule),
        "control_year_schedule_meetings": len(control_schedule),
        "control_year_session_comparisons": len(control_checks),
        "control_year_same_start": sum(c["status"] == "same_start" for c in control_checks),
        "control_year_start_mismatch": sum(c["status"] == "start_mismatch" for c in control_checks),
        "control_year_missing_from_circuit_feed": sum(c["status"] == "missing_from_circuit_feed" for c in control_checks),
        "control_year_timestamp_missing": sum(c["status"] == "timestamp_missing" for c in control_checks),
        "target_year_session_comparisons": len(all_checks),
        "same_start": sum(c["status"] == "same_start" for c in all_checks),
        "start_mismatch": sum(c["status"] == "start_mismatch" for c in all_checks),
        "missing_from_circuit_feed": sum(c["status"] == "missing_from_circuit_feed" for c in all_checks),
        "timestamp_missing": sum(c["status"] == "timestamp_missing" for c in all_checks),
        "official_pages_checked": len(pages),
        "official_pages_http_ok": sum(p.get("status") == 200 for p in pages),
        "official_pages_with_session_labels": sum(bool(p.get("session_labels_found")) for p in pages),
        "official_page_sessions_parsed": parsed_page_sessions,
        "official_pages_with_parsed_schedule": sum(bool(p.get("parsed_schedule_sessions")) for p in pages),
        "note": (
            "O feed de circuitos pode não informar a temporada explicitamente; "
            "o feed de schedule é filtrado pelo campo Season. Páginas HTML são "
            "sondadas como evidência, não usadas para sobrescrever horários."
        ),
    }
    return {
        "summary": summary,
        "circuit_feed": {"url": CIRCUITS_URL, "rows": len(circuit_rows)},
        "schedule_feed": {"url": SCHEDULE_URL, "seasons": seasons},
        "target_year_comparisons": comparisons,
        "control_year_comparisons": control_comparisons,
        "race_assembly_api_probe": race_assembly_probe,
        "official_pages": pages,
    }


def compare_api_sessions_to_pages(race_probe, pages, year):
    """Compara o UTC calculado com o My Time renderizado nas páginas oficiais."""
    page_by_slug = {page.get("slug"): page for page in pages}
    all_meetings = race_probe.get("all_2027_meetings", {}).get("meetings", [])
    checked = matched_utc = 0
    offset_mismatches = []
    runner_offset = datetime.now().astimezone().utcoffset()
    runner_offset_minutes = int(runner_offset.total_seconds() // 60) if runner_offset else 0

    for meeting in all_meetings:
        page = page_by_slug.get(meeting.get("slug"), {})
        page_rows = {
            (row.get("name") or "").casefold(): row
            for row in page.get("parsed_schedule_sessions", [])
        }
        for session in meeting.get("sessions", []):
            row = page_rows.get((session.get("name") or "").casefold())
            if not row:
                continue
            date_text = re.sub(r"\bSept\b", "Sep", row.get("date", ""))
            try:
                page_time = datetime.strptime(
                    f"{date_text} {year} {row['start_time']}", "%d %b %Y %H:%M"
                )
                local_time = datetime.fromisoformat(session["start"])
            except (KeyError, TypeError, ValueError):
                continue
            checked += 1
            calculated_utc = session.get("start_utc")
            if calculated_utc:
                utc_time = datetime.fromisoformat(calculated_utc.replace("Z", "+00:00")).replace(tzinfo=None)
                if page_time == utc_time:
                    matched_utc += 1
            inferred_offset = int((local_time - page_time).total_seconds() // 60)
            timezone_id = meeting.get("meeting_timezone")
            try:
                zone = get_event_zone(timezone_id) if timezone_id else None
                timezone_offset = local_time.replace(tzinfo=zone).utcoffset() if zone else None
            except (ValueError, ZoneInfoNotFoundError):
                timezone_offset = None
            timezone_minutes = int(timezone_offset.total_seconds() // 60) if timezone_offset is not None else None
            if timezone_minutes != inferred_offset:
                offset_mismatches.append({
                    "slug": meeting.get("slug"),
                    "session": session.get("name"),
                    "session_date": session.get("start"),
                    "meeting_timezone": timezone_id,
                    "timezone_offset_minutes": timezone_minutes,
                    "offset_inferred_from_official_page_minutes": inferred_offset,
                })

    return {
        "runner_local_utc_offset_minutes": runner_offset_minutes,
        "page_session_comparisons": checked,
        "page_times_matching_converted_api_utc": matched_utc,
        "page_time_mismatches": checked - matched_utc,
        "iana_timezone_offset_mismatches": len(offset_mismatches),
        "timezone_offset_mismatches": offset_mismatches,
    }


def markdown_report(report):
    s = report["summary"]
    lines = [
        f"# Diagnóstico dos feeds oficiais da F1 — {s['target_year']}",
        "",
        f"- Temporadas encontradas no feed schedule: {', '.join(s['feed_seasons_found']) or 'nenhuma'}",
        f"- Registros no feed de circuitos: {s['circuit_feed_rows']}",
        f"- Registros no feed schedule: {s['schedule_feed_rows']}",
        f"- Etapas no ano-alvo: {s['target_year_schedule_meetings']}",
        f"- Etapas no ano de controle ({s['control_year']}): {s['control_year_schedule_meetings']}",
        f"- Comparações no ano de controle: {s['control_year_session_comparisons']}",
        f"- Horários idênticos no controle: {s['control_year_same_start']}",
        f"- Divergências no controle: {s['control_year_start_mismatch']}",
        f"- Comparações de sessões do ano-alvo: {s['target_year_session_comparisons']}",
        f"- Horários idênticos: {s['same_start']}",
        f"- Divergências: {s['start_mismatch']}",
        f"- Sessões ausentes no feed de circuitos: {s['missing_from_circuit_feed']}",
        f"- Horários ausentes: {s['timestamp_missing']}",
        f"- Páginas oficiais acessíveis: {s['official_pages_http_ok']}/{s['official_pages_checked']}",
        f"- Páginas com rótulos de sessão detectáveis: {s['official_pages_with_session_labels']}/{s['official_pages_checked']}",
        f"- Páginas com programação extraída: {s['official_pages_with_parsed_schedule']}/{s['official_pages_checked']}",
        f"- Sessões extraídas das páginas oficiais: {s['official_page_sessions_parsed']}",
        f"- Endpoint JSON interno da F1 (Brasil 2026): {report['race_assembly_api_probe'].get('control_2026', {}).get('status', report['race_assembly_api_probe'].get('status'))}",
        f"- Endpoint JSON interno da F1 (Brasil {s['target_year']}): {report['race_assembly_api_probe'].get('target_2027', {}).get('status', report['race_assembly_api_probe'].get('status'))}",
        f"- GPs com JSON disponível em {s['target_year']}: {report['race_assembly_api_probe'].get('all_2027_meetings', {}).get('http_ok', 0)}/24",
        f"- Sessões retornadas pelo JSON: {report['race_assembly_api_probe'].get('all_2027_meetings', {}).get('sessions_total', 0)}",
        f"- Etapas com fuso IANA associado: {report['race_assembly_api_probe'].get('all_2027_meetings', {}).get('timezone_id_matched', 0)}/24",
        f"- Sessões comparadas com horários My Time: {report['race_assembly_api_probe'].get('page_time_validation', {}).get('page_session_comparisons', 0)}",
        f"- Horários My Time coincidentes com UTC calculado: {report['race_assembly_api_probe'].get('page_time_validation', {}).get('page_times_matching_converted_api_utc', 0)}",
        f"- Divergências após aplicar fuso IANA/DST: {report['race_assembly_api_probe'].get('page_time_validation', {}).get('iana_timezone_offset_mismatches', 0)}",
        "",
        "## Comparação por etapa",
        "",
    ]
    for meeting in report["target_year_comparisons"]:
        lines.append(f"### Rodada {meeting['meeting_number']} — {meeting.get('meeting_name') or 'nome não informado'}")
        if "checks" not in meeting:
            lines.append(f"- {meeting['status']}")
        else:
            for check in meeting["checks"]:
                detail = ""
                if check.get("status") == "start_mismatch":
                    detail = f" (schedule: {check.get('schedule_start')}; circuit: {check.get('circuit_start')})"
                lines.append(f"- {check['session']}: **{check['status']}**{detail}")
        lines.append("")
    lines.extend([
        "## Controle entre feeds — " + str(s["control_year"]),
        "",
    ])
    for meeting in report["control_year_comparisons"]:
        lines.append(f"### Rodada {meeting['meeting_number']} — {meeting.get('meeting_name') or 'nome não informado'}")
        if "checks" not in meeting:
            lines.append(f"- {meeting['status']}")
        else:
            for check in meeting["checks"]:
                detail = ""
                if check.get("status") == "start_mismatch":
                    detail = f" (schedule: {check.get('schedule_start')}; circuit: {check.get('circuit_start')})"
                lines.append(f"- {check['session']}: **{check['status']}**{detail}")
        lines.append("")
    lines.extend([
        "## Páginas oficiais",
        "",
        "A sondagem extrai as linhas visíveis de programação (data, sessão e hora) do HTML, "
        "além de registrar rótulos e timestamps ISO. Os horários de página podem estar em My Time; "
        "não são comparados como UTC sem confirmar o fuso de exibição.",
        "",
    ])
    for page in report["official_pages"]:
        lines.append(f"- {page['url']}: HTTP {page.get('status') or 'falhou'}; "
                     f"programação extraída={len(page.get('parsed_schedule_sessions', []))}; "
                     f"rótulos={len(page.get('session_labels_found', []))}; "
                     f"timestamps ISO={len(page.get('iso_timestamps_found', []))}"
                     + (f"; erro={page['error']}" if page.get("error") else ""))
    lines.extend(["", f"> {s['note']}", ""])
    return "\n".join(lines)


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--year", type=int, default=2027)
    parser.add_argument("--control-year", type=int, default=2026)
    parser.add_argument("--output-dir", default="diagnostico-f1-oficial")
    parser.add_argument("--skip-pages", action="store_true")
    args = parser.parse_args()

    out = Path(args.output_dir)
    out.mkdir(parents=True, exist_ok=True)
    errors = []
    payloads = {}
    for label, url in (("circuits", CIRCUITS_URL), ("schedule", SCHEDULE_URL)):
        try:
            payload, status = fetch_json(url)
            payloads[label] = payload
            print(f"{label}: HTTP {status}")
        except Exception as exc:  # diagnóstico deve registrar falhas de fonte
            errors.append(f"{label}: {type(exc).__name__}: {exc}")
            print(errors[-1], file=sys.stderr)

    if errors:
        (out / "erros.txt").write_text("\n".join(errors) + "\n", encoding="utf-8")
        return 2

    try:
        report = build_report(
            args.year, args.control_year, payloads["circuits"], payloads["schedule"],
            not args.skip_pages,
        )
    except Exception as exc:
        (out / "erro_estrutura.txt").write_text(
            f"{type(exc).__name__}: {exc}\n", encoding="utf-8"
        )
        print(f"Resposta inesperada dos feeds: {exc}", file=sys.stderr)
        return 3

    (out / "relatorio.json").write_text(
        json.dumps(report, ensure_ascii=False, indent=2) + "\n", encoding="utf-8"
    )
    (out / "relatorio.md").write_text(markdown_report(report), encoding="utf-8")
    print(markdown_report(report))
    # Um feed sem a temporada solicitada é um resultado diagnóstico válido,
    # não uma falha do workflow. Falhas HTTP/JSON/estrutura retornam erro acima.
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
