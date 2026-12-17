"""Diagnóstico complementar da programação MotoGP 2027.

Não altera calendários do app. Inspeciona o campo schedule do Broadcast API e
consulta a família Results API (seasons/events/categories/sessions).
"""
import json
import urllib.error
import urllib.parse
import urllib.request
from collections import Counter

BASE = "https://api.motogp.pulselive.com/motogp/v1"
HEADERS = {"User-Agent": "Mozilla/5.0", "Accept": "application/json"}
ANO = 2027


def get(path):
    url = BASE + path
    req = urllib.request.Request(url, headers=HEADERS)
    try:
        with urllib.request.urlopen(req, timeout=25) as response:
            raw = response.read().decode("utf-8")
            print(f"HTTP {response.status} | {url} | {len(raw)} bytes")
            return json.loads(raw)
    except urllib.error.HTTPError as exc:
        body = exc.read().decode("utf-8", errors="replace")[:500]
        print(f"HTTP {exc.code} | {url} | {body}")
    except Exception as exc:  # noqa: BLE001
        print(f"ERRO | {url} | {type(exc).__name__}: {exc}")
    return None


def as_list(value):
    if isinstance(value, list):
        return value
    if isinstance(value, dict):
        for key in ("data", "results", "items"):
            if isinstance(value.get(key), list):
                return value[key]
    return []


def inspecionar_broadcast_schedule():
    print("\n===== BROADCAST API: CAMPO schedule =====")
    eventos = as_list(get(f"/events?seasonYear={ANO}"))
    gps = [e for e in eventos if e.get("kind") == "GP"]
    print("GPs:", len(gps))
    tipos = Counter(type(e.get("schedule")).__name__ for e in gps)
    print("Tipos de schedule:", dict(tipos))
    com_schedule = 0
    for evento in gps:
        valor = evento.get("schedule")
        if valor not in (None, "", [], {}):
            com_schedule += 1
            print(
                "SCHEDULE NÃO VAZIO:",
                evento.get("sequence"), evento.get("shortname"),
                json.dumps(valor, ensure_ascii=False)[:5000],
            )
    print("GPs com schedule não vazio:", com_schedule, "/", len(gps))


def inspecionar_results_api():
    print("\n===== RESULTS API: TEMPORADA / EVENTOS / SESSÕES =====")
    temporadas = as_list(get("/results/seasons"))
    temporada = next(
        (x for x in temporadas if int(x.get("year") or 0) == ANO), None
    )
    if not temporada:
        print("Temporada 2027 não encontrada em /results/seasons")
        return
    season_id = temporada.get("id")
    print("Season UUID:", season_id)

    eventos = as_list(get(
        "/results/events?" + urllib.parse.urlencode({"seasonUuid": season_id})
    ))
    print("Eventos Results API:", len(eventos))
    if not eventos:
        return

    categorias = as_list(get(
        "/results/categories?" + urllib.parse.urlencode({"seasonUuid": season_id})
    ))
    categorias = [
        c for c in categorias
        if str(c.get("legacy_id") or "") in {"1", "2", "3"}
        or str(c.get("name") or "").lower().replace("™", "") in {"motogp", "moto2", "moto3"}
    ]
    print("Categorias:", [
        (c.get("name"), c.get("legacy_id"), c.get("id")) for c in categorias
    ])

    total = Counter()
    for evento in eventos:
        event_id = evento.get("id")
        if not event_id:
            continue
        nome = evento.get("sponsored_name") or evento.get("name") or event_id
        por_categoria = {}
        for categoria in categorias:
            category_id = categoria.get("id")
            if not category_id:
                continue
            query = urllib.parse.urlencode({
                "eventUuid": event_id,
                "categoryUuid": category_id,
            })
            sessoes = as_list(get("/results/sessions?" + query))
            chave = categoria.get("name") or str(categoria.get("legacy_id"))
            por_categoria[chave] = [
                {
                    "date": s.get("date"),
                    "type": s.get("type"),
                    "name": s.get("name"),
                    "status": s.get("status"),
                }
                for s in sessoes
            ]
            total[chave] += len(sessoes)
        print(
            "EVENTO:", evento.get("sequence"), nome,
            "|", evento.get("date_start"), "->", evento.get("date_end"),
            "| id:", event_id,
            "| sessões:", json.dumps(por_categoria, ensure_ascii=False),
        )
    print("TOTAL SESSÕES RESULTS API:", dict(total))


if __name__ == "__main__":
    inspecionar_broadcast_schedule()
    inspecionar_results_api()
