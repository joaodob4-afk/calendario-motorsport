"""Atualiza app/src/main/assets/f2_calendar.json a partir do site oficial da F2.

Le a lista de etapas, abre cada pagina e usa os dados JSON-LD (subEvent)
com os horarios em UTC. Converte para horario de Brasilia.
Se qualquer etapa falhar na validacao, NAO altera o arquivo e sai com erro.
"""
import json
import re
import sys
from datetime import datetime, timezone
import urllib.request
from html.parser import HTMLParser
from pathlib import Path
from zoneinfo import ZoneInfo
sys.path.insert(0, str(Path(__file__).resolve().parent))
from calendario_oficial_fia import calendario_oficial, intervalo_oficial  # noqa: E402
from utilitarios import (CABECALHOS_PAGINA, gravar_se_mudou, ler_existente, localizar_evento_jsonld, obter_leitura_confirmada, parse_utc, preservar_sessoes_mesma_temporada, preservar_sessoes_temporada_anterior, temporada_encerrada, validar_cobertura_etapas_futuras)  # noqa: E402

BASE = "https://www.fiaformula2.com"
TEMPORADA_ATUAL = datetime.now().year
SAIDA = Path("app/src/main/assets/f2_calendar.json")
BRASILIA = ZoneInfo("America/Sao_Paulo")

# slug do site -> (circuito, pais, fuso local do circuito)
CIRCUITOS = {
    "sakhir": ("Sakhir", "Bahrein", "Asia/Bahrain"),
    "jeddah": ("Jeddah", "Arábia Saudita", "Asia/Riyadh"),
    "istanbul": ("Istanbul Park", "Türkiye", "Europe/Istanbul"),
    "mexico-city": ("Autódromo Hermanos Rodríguez", "México", "America/Mexico_City"),
    "melbourne": ("Melbourne", "Austrália", "Australia/Melbourne"),
    "miami-gardens": ("Miami", "Estados Unidos", "America/New_York"),
    "montreal": ("Montreal", "Canadá", "America/Toronto"),
    "monte-carlo": ("Monte Carlo", "Mônaco", "Europe/Monaco"),
    "barcelona": ("Barcelona", "Espanha", "Europe/Madrid"),
    "spielberg": ("Spielberg", "Áustria", "Europe/Vienna"),
    "silverstone": ("Silverstone", "Reino Unido", "Europe/London"),
    "spa-francorchamps": ("Spa-Francorchamps", "Bélgica", "Europe/Brussels"),
    "budapest": ("Budapeste", "Hungria", "Europe/Budapest"),
    "monza": ("Monza", "Itália", "Europe/Rome"),
    "madrid": ("Madrid", "Espanha", "Europe/Madrid"),
    "baku": ("Baku City Circuit", "Azerbaijão", "Asia/Baku"),
    "lusail": ("Lusail", "Catar", "Asia/Qatar"),
    "yas-marina": ("Yas Marina", "Emirados Árabes Unidos", "Asia/Dubai"),
}


def baixar_com_url(url):
    """Baixa a página e devolve também a URL final após redirecionamentos."""
    req = urllib.request.Request(
        url,
        headers=CABECALHOS_PAGINA,
    )
    with urllib.request.urlopen(req, timeout=30) as r:
        return r.read().decode("utf-8", errors="replace"), r.geturl()


def baixar(url):
    return baixar_com_url(url)[0]


class LinksParser(HTMLParser):
    def __init__(self, temporada):
        super().__init__()
        self.temporada = temporada
        self.links = set()

    def handle_starttag(self, tag, attrs):
        if tag.lower() != "a":
            return
        for nome, valor in attrs:
            if nome.lower() == "href" and valor:
                m = re.search(rf"/en/racing/{self.temporada}/([^/?#]+)", valor)
                if m:
                    self.links.add(m.group(1))


def listar_slugs(html, temporada=None):
    temporada = temporada or TEMPORADA_ATUAL
    p = LinksParser(temporada)
    p.feed(html)
    return sorted(p.links)


def descobrir_calendario():
    """Descobre calendários por URL oficial estável e usa rotas por ano como fallback.

    A rota /en/racing pode redirecionar para a temporada publicada no site.
    Só aceitamos a página se o ano final corresponder à temporada procurada,
    evitando trocar de temporada antes da hora.
    """
    # No começo do ano, enquanto o site não publica a nova temporada, mantém a anterior
    # (o arquivo não muda) em vez de falhar todos os dias.
    existente = ler_existente(SAIDA) or {}
    temporada_cache = int(existente.get("temporada") or 0)
    cache_futuro_oficial = (
        temporada_cache > TEMPORADA_ATUAL
        and bool(calendario_oficial("F2", temporada_cache))
    )
    cache_da_temporada_atual_terminou = (
        temporada_cache == TEMPORADA_ATUAL
        and temporada_encerrada(existente, datetime.now(ZoneInfo("America/Sao_Paulo")).date())
    )
    # Se o calendário oficial da próxima temporada já foi publicado e o cache
    # já aponta para ela, não voltamos à temporada corrente em atualizações
    # manuais/automáticas. Sem cache futuro, só avançamos após o fim confirmado.
    if cache_futuro_oficial:
        temporadas = (temporada_cache, TEMPORADA_ATUAL, TEMPORADA_ATUAL - 1)
    elif cache_da_temporada_atual_terminou:
        temporadas = (TEMPORADA_ATUAL + 1, TEMPORADA_ATUAL, TEMPORADA_ATUAL - 1)
    else:
        temporadas = (TEMPORADA_ATUAL, TEMPORADA_ATUAL - 1)

    for temporada in temporadas:
        indice_observado = False
        urls = (f"{BASE}/en/racing/{temporada}", f"{BASE}/en/racing")
        visitadas = set()
        for url in urls:
            if url in visitadas:
                continue
            visitadas.add(url)
            amostras = []
            for _ in range(2):
                try:
                    html, url_final = baixar_com_url(url)
                except Exception as erro:
                    print(f"Calendário F2 {temporada} indisponível em {url}: {erro}")
                    amostras = []
                    break

                # Se a URL final expõe um ano, ele precisa coincidir com o alvo.
                # Algumas versões do site podem trocar a rota por uma URL canônica
                # sem ano; nesse caso, os links das etapas precisam carregar
                # explicitamente o ano solicitado.
                ano_url = re.search(r"/en/racing/(\d{4})(?:/|$)", url_final)
                if ano_url and int(ano_url.group(1)) != temporada:
                    amostras = []
                    break

                slugs = listar_slugs(html, temporada)
                if not slugs:
                    amostras = []
                    break
                indice_observado = True
                amostras.append(slugs)

            # Uma resposta isolada pode vir truncada. Só usamos o índice quando
            # duas leituras independentes da mesma rota apresentam as mesmas etapas.
            if len(amostras) == 2 and amostras[0] == amostras[1]:
                return temporada, amostras[0]
            if len(amostras) == 2:
                print(f"Índice F2 {temporada} mudou entre leituras; tentando outra rota.")
        if temporada == TEMPORADA_ATUAL and indice_observado:
            print("Índice F2 atual sem confirmação; preservando a temporada já publicada.")
            return None, []
        oficiais = calendario_oficial("F2", temporada)
        if oficiais:
            print(f"Usando datas oficiais da FIA para a temporada {temporada} (F2).")
            return temporada, [etapa["slug"] for etapa in oficiais]
        print(f"Calendário F2 {temporada} ainda não publicado como página de etapas.")
    return None, []


def sub_eventos(html):
    """Extrai subEvent de JSON-LD em objeto, lista ou grafo @graph."""
    blocos = re.findall(
        r'<script[^>]*application/ld\+json[^>]*>(.*?)</script>', html, flags=re.S
    )

    def procurar(dados):
        if isinstance(dados, dict):
            eventos = dados.get("subEvent")
            if isinstance(eventos, list) and eventos:
                return eventos
            # JSON-LD pode envolver a entidade em @graph ou em objetos aninhados.
            for valor in dados.values():
                encontrados = procurar(valor)
                if encontrados:
                    return encontrados
        elif isinstance(dados, list):
            for item in dados:
                encontrados = procurar(item)
                if encontrados:
                    return encontrados
        return []

    for bloco in blocos:
        try:
            dados = json.loads(bloco)
        except ValueError:
            continue
        eventos = procurar(dados)
        if eventos:
            return eventos
    return []


def traduzir_sessoes(subs):
    """Retorna lista de (nome_pt, datetime_utc) em ordem cronologica."""
    itens = []
    for s in subs:
        nome = (s.get("name") or "").split(" - ")[0].strip()
        itens.append((nome, parse_utc(s["startDate"])))
    itens.sort(key=lambda x: x[1])

    corridas = [i for i, (n, _) in enumerate(itens) if n.lower() == "race"]
    resultado = []
    for idx, (nome, dt) in enumerate(itens):
        baixo = nome.lower()
        if baixo.startswith("practice"):
            pt = "Treino Livre"
        elif baixo.startswith("qualifying"):
            g = re.search(r"group\s*([ab])", baixo)
            pt = "Classificação" + (f" Grupo {g.group(1).upper()}" if g else "")
        elif "sprint" in baixo:
            pt = "Corrida Sprint"
        elif "feature" in baixo:
            pt = "Corrida Feature"
        elif baixo == "race":
            # Etapa normal: 2 corridas (Sprint, Feature). Etapa "supersized"
            # (ex.: Baku 2026): Sprint + 2 Features. A 1a é sempre a Sprint.
            if len(corridas) == 1:
                pt = "Corrida Feature"
            else:
                pt = "Corrida Sprint" if corridas.index(idx) == 0 else "Corrida Feature"
        else:
            # Nome novo no site: mantém o texto original em vez de recusar a atualização.
            print(f"AVISO: sessão desconhecida {nome!r}; mantendo o nome original")
            pt = nome or "Sessão"
        resultado.append((pt, dt))

    # Nomes repetidos na mesma etapa ganham número (ex.: Feature 1 e 2).
    total = {}
    for pt, _ in resultado:
        total[pt] = total.get(pt, 0) + 1
    visto = {}
    final = []
    for pt, dt in resultado:
        if total[pt] > 1:
            visto[pt] = visto.get(pt, 0) + 1
            pt = f"{pt} {visto[pt]}"
        final.append((pt, dt))
    return final


def avisos_de_horario(slug, sessoes):
    """Lista (sem recusar a atualização) sessões com o mesmo dia e horário em Brasília.

    Não é um erro: o app apenas mostra as duas sessões. Serve de alerta no log.
    """
    vistos = {}
    avisos = []
    for nome, instante in sessoes:
        local = instante.astimezone(BRASILIA)
        chave = (local.strftime("%d/%m/%Y"), local.strftime("%H:%M"))
        anterior = vistos.get(chave)
        if anterior is not None:
            avisos.append(
                f"{slug}: {anterior!r} e {nome!r} aparecem no mesmo "
                f"horário de Brasília ({chave[0]} {chave[1]})"
            )
        vistos[chave] = nome
    return avisos


def montar_etapa(slug, html, intervalo_datas=None):
    metadados = CIRCUITOS.get(slug)
    if metadados:
        circuito, pais, fuso = metadados
    else:
        localizacao = localizar_evento_jsonld(html)
        endereco = (localizacao or {}).get("endereco", "")
        partes = [parte.strip() for parte in endereco.split(",") if parte.strip()]
        circuito = (localizacao or {}).get("nome", "")
        if not circuito or len(partes) < 2 or partes[-1].casefold() == circuito.casefold():
            raise ValueError(f"{slug}: localização oficial sem circuito e país identificáveis")
        pais = partes[-1]
        fuso = None
    sessoes = traduzir_sessoes(sub_eventos(html))
    local = ZoneInfo(fuso) if fuso else BRASILIA

    # O site oficial ainda publica os horários de Yas Marina como meia-noite
    # local (placeholder), inclusive com sessões diferentes no mesmo instante.
    # Nessa situação, preservamos as datas locais do evento e não inventamos horas.
    horarios_pendentes = (
        slug == "yas-marina"
        and bool(sessoes)
        and all(
            dt.astimezone(local).hour == 0
            and dt.astimezone(local).minute == 0
            for _, dt in sessoes
        )
    )

    if horarios_pendentes:
        print(f"{slug}: horários oficiais ainda não publicados; usando A confirmar")
    else:
        for aviso in avisos_de_horario(slug, sessoes):
            print("AVISO", aviso)

    fmt = "%d/%m/%Y"
    if not sessoes:
        if not intervalo_datas:
            raise ValueError(f"{slug}: nenhuma sessão encontrada e sem datas oficiais")
        inicio_oficial, fim_oficial = intervalo_datas
        inicio_data = datetime.strptime(inicio_oficial, "%Y-%m-%d").date()
        fim_data = datetime.strptime(fim_oficial, "%Y-%m-%d").date()
        return {
            "_inicio_utc": datetime.combine(inicio_data, datetime.min.time(), tzinfo=timezone.utc),
            "circuito": circuito,
            "pais": pais,
            "inicio": inicio_data.strftime(fmt),
            "fim": fim_data.strftime(fmt),
            "sessoes": [],
        }
    inicio_evento = datetime.strptime(intervalo_datas[0], "%Y-%m-%d").date() if intervalo_datas else sessoes[0][1].astimezone(local).date()
    fim_evento = datetime.strptime(intervalo_datas[1], "%Y-%m-%d").date() if intervalo_datas else sessoes[-1][1].astimezone(local).date()
    return {
        "_inicio_utc": datetime.combine(inicio_evento, datetime.min.time(), tzinfo=timezone.utc),
        "circuito": circuito,
        "pais": pais,
        "inicio": inicio_evento.strftime(fmt),
        "fim": fim_evento.strftime(fmt),
        "sessoes": [
            {
                "nome": nome,
                "data": (dt.astimezone(local) if horarios_pendentes else dt.astimezone(BRASILIA)).strftime(fmt),
                "horario": "A confirmar" if horarios_pendentes else dt.astimezone(BRASILIA).strftime("%H:%M"),
            }
            for nome, dt in sessoes
        ],
    }



def obter_etapa_confirmada(slug, temporada):
    intervalo = intervalo_oficial("F2", temporada, slug)
    url = f"{BASE}/en/racing/{temporada}/{slug}"
    try:
        html = obter_leitura_confirmada(
            lambda: baixar(url),
            lambda pagina: sorted(
                (evento.get("name", ""), evento.get("startDate", ""))
                for evento in sub_eventos(pagina)
            ),
            f"F2 {slug}",
        )
    except Exception:
        if not intervalo:
            raise
        print(f"{slug}: página detalhada ainda indisponível; usando somente as datas oficiais da FIA.")
        html = ""
    return montar_etapa(slug, html, intervalo)


def main():
    print("Consultando páginas oficiais da F2...")
    temporada, slugs = descobrir_calendario()
    print("Temporada selecionada:", temporada)
    print("Etapas encontradas:", len(slugs))
    if not slugs:
        print("ERRO: nenhuma etapa encontrada. Nada foi alterado.")
        return 1

    etapas = []
    for slug in slugs:
        try:
            etapas.append(obter_etapa_confirmada(slug, temporada))
            print("OK  ", slug)
        except Exception as e:
            print("ERRO", slug, "->", e)
            print("Nada foi alterado.")
            return 1

    etapas.sort(key=lambda e: e["_inicio_utc"])
    for n, e in enumerate(etapas, start=1):
        e.pop("_inicio_utc")
        e["etapa"] = n
    etapas = [
        {k: e[k] for k in ("etapa", "circuito", "pais", "inicio", "fim", "sessoes")}
        for e in etapas
    ]

    novo = {"indice_confirmado": True, "temporada": temporada, "categoria": "F2", "etapas": etapas}
    existente = ler_existente(SAIDA) or {}
    validar_cobertura_etapas_futuras(
        novo, existente, datetime.now(ZoneInfo("America/Sao_Paulo")).date(),
        lambda etapa: (
            str(etapa.get("circuito") or "").strip().casefold(),
            str(etapa.get("pais") or "").strip().casefold(),
        ),
    )
    preservadas_mesma = preservar_sessoes_mesma_temporada(novo, existente)
    preservadas = preservar_sessoes_temporada_anterior(novo, existente)
    print(f"Sessões preservadas da temporada atual: {preservadas_mesma}")
    print(f"Sessões provisórias recuperadas da temporada anterior: {preservadas}")
    if not gravar_se_mudou(SAIDA, novo):
        print("Sem mudanças no calendário.")
        return 0

    print("Calendário atualizado:", SAIDA)
    return 0


if __name__ == "__main__":
    sys.exit(main())