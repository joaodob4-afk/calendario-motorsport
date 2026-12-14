"""Atualiza app/src/main/assets/indycar_calendar.json a partir do site oficial
da IndyCar (indycar.com/Schedule + pagina de cada etapa).

Horarios do site estao em ET (America/New_York); o JSON sai em horario de
Brasilia. Se a validacao falhar, NAO altera o arquivo e sai com erro.
"""
import html as htmllib
import re
import sys
from datetime import datetime
from pathlib import Path
from zoneinfo import ZoneInfo
sys.path.insert(0, str(Path(__file__).resolve().parent))
from utilitarios import (baixar_texto, formatar_data as fmt, gravar_se_mudou, ler_existente, obter_leitura_confirmada, preservar_sessoes_temporada_anterior)  # noqa: E402


def baixar(url):
    return baixar_texto(url, tentativas=3)

BASE = "https://www.indycar.com"
LISTA = BASE + "/Schedule"
SAIDA = Path("app/src/main/assets/indycar_calendar.json")

NY = ZoneInfo("America/New_York")
BRASILIA = ZoneInfo("America/Sao_Paulo")

MESES = {
    m: i
    for i, m in enumerate(
        ["Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec"],
        start=1,
    )
}

PROVINCIAS_CANADA = {
    "Alberta", "British Columbia", "Manitoba", "New Brunswick",
    "Newfoundland and Labrador", "Nova Scotia", "Ontario", "Prince Edward Island",
    "Quebec", "Saskatchewan", "Northwest Territories", "Nunavut", "Yukon",
}
ESTADOS_EUA = {
    "Alabama", "Alaska", "Arizona", "Arkansas", "California", "Colorado",
    "Connecticut", "Delaware", "Florida", "Georgia", "Hawaii", "Idaho",
    "Illinois", "Indiana", "Iowa", "Kansas", "Kentucky", "Louisiana",
    "Maine", "Maryland", "Massachusetts", "Michigan", "Minnesota",
    "Mississippi", "Missouri", "Montana", "Nebraska", "Nevada",
    "New Hampshire", "New Jersey", "New Mexico", "New York",
    "North Carolina", "North Dakota", "Ohio", "Oklahoma", "Oregon",
    "Pennsylvania", "Rhode Island", "South Carolina", "South Dakota",
    "Tennessee", "Texas", "Utah", "Vermont", "Virginia", "Washington",
    "West Virginia", "Wisconsin", "Wyoming", "District of Columbia",
}
PAISES_INTERNACIONAIS = {
    "Spain": "Espanha",
    "United States": "Estados Unidos",
    "United States of America": "Estados Unidos",
    "USA": "Estados Unidos",
    "US": "Estados Unidos",
    "Canada": "Canadá",
    "Mexico": "México",
}
PREFIXO = "NTT INDYCAR SERIES - "


def validar_cartoes_fonte(cartoes):
    """Aceita a quantidade publicada pela fonte, mas nunca uma lista vazia."""
    if not cartoes:
        raise ValueError("Nenhuma etapa encontrada na fonte oficial")
    return cartoes


def obter_cartoes_confirmados():
    """Confirma que duas leituras do índice oficial apresentam os mesmos cartões."""
    primeira = validar_cartoes_fonte(extrair_cartoes(baixar(LISTA)))
    segunda = validar_cartoes_fonte(extrair_cartoes(baixar(LISTA)))
    if primeira != segunda:
        raise ValueError("Índice oficial mudou entre leituras; atualização cancelada")
    return segunda


def linhas_de_texto(trecho):
    trecho = re.sub(
        r"<script[\s\S]*?</script>|<style[\s\S]*?</style>|<svg[\s\S]*?</svg>", "", trecho
    )
    t = re.sub(r"<[^>]+>", "\n", trecho)
    t = htmllib.unescape(t).replace("\xa0", " ")
    linhas = [re.sub(r"\s+", " ", l).strip() for l in t.split("\n")]
    return [l for l in linhas if l]


def escolher_ano_cartoes(cartoes_por_ano, hoje=None):
    """Escolhe a temporada mais próxima que ainda não terminou.

    Só permite a temporada seguinte ao ano atual. Isso evita que um cartão
    futuro isolado (por exemplo, de 2028) faça o app pular uma temporada inteira.
    """
    hoje = hoje or datetime.now(NY).date()
    anos = sorted(
        ano for ano, cartoes in cartoes_por_ano.items()
        if cartoes and ano <= hoje.year + 1
    )
    if not anos:
        raise ValueError("Nenhuma temporada atual ou próxima encontrada na fonte oficial")

    if hoje.year in anos:
        atuais = cartoes_por_ano[hoje.year].values()
        datas = [
            datetime(hoje.year, cartao["data"][0], cartao["data"][1]).date()
            for cartao in atuais if cartao.get("data")
        ]
        # Sem datas completas não é seguro concluir que a temporada terminou.
        sem_data = any(not cartao.get("data") for cartao in atuais)
        if sem_data or not datas or max(datas) >= hoje:
            return hoje.year

    futuras = [ano for ano in anos if ano > hoje.year]
    if futuras:
        return min(futuras)
    anteriores = [ano for ano in anos if ano <= hoje.year]
    return max(anteriores)


def extrair_cartoes(html):
    """Retorna os cartões da temporada atual ou da próxima já publicada."""
    padrao = re.compile(r'<a href="(/Schedule/(\d{4})/([^"/?#]+))"[^>]*class="event-card-link"')
    achados = list(padrao.finditer(html))
    if not achados:
        raise ValueError("Nenhum cartão de etapa encontrado")

    cartoes_por_ano = {}
    for i, m in enumerate(achados):
        ano = int(m.group(2))
        slug = m.group(3)
        cartoes = cartoes_por_ano.setdefault(ano, {})
        if slug in cartoes:
            continue

        fim = achados[i + 1].start() if i + 1 < len(achados) else m.end() + 8000
        bloco = html[m.start() : min(fim, m.start() + 12000)]

        def pegar(classe):
            r = re.search(r'class="' + classe + r'"[^>]*>(.*?)</', bloco, re.S)
            return htmllib.unescape(r.group(1)).strip() if r else ""

        # No site, a data e a hora de cada cartão aparecem ANTES do link do
        # próprio cartão (ou seja, no fim do trecho do cartão anterior).
        inicio_trecho = achados[i - 1].start() if i > 0 else max(0, m.start() - 8000)
        anterior = linhas_de_texto(html[inicio_trecho : m.start()])

        data = hora = None
        for l in reversed(anterior):
            mm = re.fullmatch(r"([A-Z][a-z]{2}) (\d{1,2})", l)
            if mm and mm.group(1) in MESES and data is None:
                data = (MESES[mm.group(1)], int(mm.group(2)))
            mh = re.fullmatch(r"(\d{1,2}):(\d{2}) ?([AP]M) ET", l)
            if mh and hora is None:
                hora = (int(mh.group(1)), int(mh.group(2)), mh.group(3))
            if data and hora:
                break

        cartoes[slug] = {
            "slug": slug,
            "ano": ano,
            "titulo": pegar("event-card-title"),
            "pista": pegar("event-card-track-name"),
            "local": pegar("event-card-track-location"),
            "data": data,
            "hora": hora,
        }

    ano = escolher_ano_cartoes(cartoes_por_ano)
    return cartoes_por_ano[ano]


def converter_hora(ano, mes, dia, h, m, ampm):
    h = h % 12 + (12 if ampm.upper() == "PM" else 0)
    return datetime(ano, mes, dia, h, m, tzinfo=NY)


def traduzir(nome):
    n = nome.strip()
    m = re.fullmatch(r"Practice (\d+)", n)
    if m:
        return f"Treino Livre {m.group(1)}"
    if n in ("Qualifications", "Qualification"):
        return "Classificação"
    if n.startswith("Qualifying"):
        return "Classificação" + n[len("Qualifying"):]
    if n == "Race":
        return "Corrida"
    m = re.fullmatch(r"Race (\d+)", n)
    if m:
        return f"Corrida {m.group(1)}"
    if n == "Practice":
        return "Treino Livre"
    if n == "Final Practice":
        return "Treino Final"
    if n == "High Line & Final Practice":
        return "Treino Final (High Line)"
    if n == "Warmup":
        return "Warm-up"
    if n == "Carb Day Final Practice":
        return "Treino Final (Carb Day)"
    if n == "Pit Stop Competition":
        return "Competição de Pit Stop"
    return n


def nome_de_sessao_publicada(nome):
    """Reconhece rótulos de sessão da página oficial mesmo sem o prefixo da série."""
    return bool(re.fullmatch(
        r"(?:Practice(?: \d+)?|Qualifications?|Qualifying.*|Race(?: \d+)?|"
        r"Final Practice|High Line & Final Practice|Warmup|"
        r"Carb Day Final Practice|Pit Stop Competition)",
        nome.strip(),
    ))


def extrair_sessoes(html, ano):
    linhas = linhas_de_texto(html)

    # O site oficial passou a usar "Toggle Schedule" nas páginas atuais;
    # versões antigas usavam "Download Weekend Schedule". Aceitamos ambos.
    ini = next((
        i for i, l in enumerate(linhas)
        if l in ("Download Weekend Schedule", "Toggle Schedule")
    ), None)
    if ini is None:
        return []
    fim = next(
        (i for i, l in enumerate(linhas[ini:], start=ini) if l in ("Find Local Radio Station", "Toggle Event Details", "Event Details")),
        len(linhas),
    )

    sessoes = []
    dia = None
    i = ini + 1
    while i < fim:
        l = linhas[i]
        md = re.fullmatch(r"[A-Za-z]+, ([A-Z][a-z]{2}) (\d{1,2})", l)
        if md and md.group(1) in MESES:
            dia = (MESES[md.group(1)], int(md.group(2)))
            i += 1
            continue

        mh = re.fullmatch(r"(\d{1,2}):(\d{2}) ?([AP]M) ET", l)
        if mh and dia and i + 1 < fim:
            desc = linhas[i + 1]
            mp = re.match(r"^(?:NTT )?INDYCAR SERIES\s*[-–]\s*(.+)$", desc)
            if mp:
                nome_bruto = mp.group(1)
            elif nome_de_sessao_publicada(desc):
                # Algumas páginas oficiais exibem os rótulos sem o prefixo da série.
                nome_bruto = desc
            else:
                i += 1
                continue

            nome = traduzir(nome_bruto)
            if nome:
                dt = converter_hora(ano, dia[0], dia[1], int(mh.group(1)), int(mh.group(2)), mh.group(3))
                sessoes.append((nome, dt, dia))
            i += 2
            continue
        i += 1

    # Remove repetições (mesmo dia e mesmo nome): fica a mais cedo.
    vistos = set()
    unicas = []
    for nome, dt, dia in sorted(sessoes, key=lambda s: s[1]):
        chave = (dia, nome)
        if chave in vistos:
            continue
        vistos.add(chave)
        unicas.append((nome, dt, dia))
    return unicas


def filtrar_corrida_da_etapa(cartao, sessoes):
    """Se a página do fim de semana lista as duas corridas, associa cada uma ao cartão correto."""
    slug = str(cartao.get("slug", "")).casefold().replace("-", "")
    correspondencia = re.search(r"race([12])$", slug)
    if not correspondencia:
        return sessoes

    corrida_da_etapa = f"Corrida {correspondencia.group(1)}"
    corridas_publicadas = {
        nome for nome, _, _ in sessoes
        if nome in ("Corrida 1", "Corrida 2")
    }
    if corridas_publicadas != {"Corrida 1", "Corrida 2"}:
        return sessoes

    return [
        sessao for sessao in sessoes
        if sessao[0] not in ("Corrida 1", "Corrida 2") or sessao[0] == corrida_da_etapa
    ]


def filtrar_pre_race_indianapolis(cartao, sessoes):
    """Remove Pre-Race somente da 110th Indianapolis 500."""
    titulo = str(cartao.get("titulo", "")).strip().casefold()
    if titulo != "110th running of the indianapolis 500":
        return sessoes
    return [sessao for sessao in sessoes if sessao[0].casefold() != "pre-race"]



def separar_local_e_pais(local):
    """Interpreta cidade/região/país sem assumir que um destino desconhecido é dos EUA."""
    partes = [parte.strip() for parte in str(local).split(",") if parte.strip()]
    if len(partes) < 2:
        raise ValueError(f"Localização oficial incompleta: {local!r}")

    ultima = partes[-1]
    if ultima in PROVINCIAS_CANADA:
        return ", ".join(partes), "Canadá"
    if ultima in ESTADOS_EUA:
        return ", ".join(partes), "Estados Unidos"

    pais = PAISES_INTERNACIONAIS.get(ultima, ultima)
    return ", ".join(partes[:-1]), pais


def montar_etapa(cartao, html_evento):
    ano = cartao["ano"]
    sessoes = filtrar_corrida_da_etapa(cartao, extrair_sessoes(html_evento, ano))
    sessoes = filtrar_pre_race_indianapolis(cartao, sessoes)

    if sessoes:
        dias = [datetime(ano, d[0], d[1]) for _, _, d in sessoes]
        inicio, fim = min(dias), max(dias)
        lista = [
            {
                "nome": nome,
                "data": fmt(dt.astimezone(BRASILIA)),
                "horario": dt.astimezone(BRASILIA).strftime("%H:%M"),
            }
            for nome, dt, _ in sessoes
        ]
    else:
        # Programação ainda não publicada: usa a data da corrida do cartão.
        if not cartao["data"]:
            raise ValueError(f"{cartao['slug']}: sem programação e sem data no cartão")
        mes, dia = cartao["data"]
        inicio = fim = datetime(ano, mes, dia)
        if cartao["hora"]:
            h, m, ap = cartao["hora"]
            dt = converter_hora(ano, mes, dia, h, m, ap).astimezone(BRASILIA)
            lista = [{"nome": "Corrida", "data": fmt(dt), "horario": dt.strftime("%H:%M")}]
        else:
            lista = [{"nome": "Corrida", "data": fmt(inicio), "horario": "A confirmar"}]

    local, pais = separar_local_e_pais(cartao["local"])

    if not cartao["titulo"]:
        raise ValueError(f"{cartao['slug']}: título ausente")

    return {
        "_ordem": inicio,
        "nome": cartao["titulo"],
        "circuito": cartao["pista"] or cartao["titulo"],
        "local": local,
        "pais": pais,
        "inicio": fmt(inicio),
        "fim": fmt(fim),
        "sessoes": lista,
    }


def obter_etapa_confirmada(cartao):
    url = f"{BASE}/Schedule/{cartao['ano']}/{cartao['slug']}"
    html_evento = obter_leitura_confirmada(
        lambda: baixar(url),
        lambda pagina: [
            (nome, instante.isoformat(), dia)
            for nome, instante, dia in extrair_sessoes(pagina, cartao["ano"])
        ],
        f"IndyCar {cartao['slug']}",
    )
    return montar_etapa(cartao, html_evento)


def preservar_sessoes_indycar_temporada_anterior(novo, anterior):
    """Recupera a programação anterior, inclusive doubleheaders no mesmo circuito.

    Quando há mais de uma etapa no mesmo circuito (Milwaukee), associa as etapas
    pela ordem das datas, mas somente se as duas temporadas tiverem a mesma
    quantidade de etapas nesse circuito. O nome da corrida muda entre temporadas;
    nesses cartões separados, Corrida 1/2 corresponde à Corrida do cartão atual.
    """
    from copy import deepcopy

    anterior_ajustado = deepcopy(anterior or {})
    etapas_novas = novo.get("etapas", [])
    etapas_antigas = anterior_ajustado.get("etapas", [])
    novas_por_pista = {}
    antigas_por_pista = {}

    def chave(etapa):
        return (
            str(etapa.get("circuito") or "").strip().casefold(),
            str(etapa.get("pais") or "").strip().casefold(),
        )

    def ordenar(etapas):
        return sorted(
            etapas,
            key=lambda etapa: datetime.strptime(etapa["inicio"], "%d/%m/%Y")
            if etapa.get("inicio") else datetime.max,
        )

    for etapa in etapas_novas:
        novas_por_pista.setdefault(chave(etapa), []).append(etapa)
    for etapa in etapas_antigas:
        antigas_por_pista.setdefault(chave(etapa), []).append(etapa)

    for pista, antigas in antigas_por_pista.items():
        novas = novas_por_pista.get(pista, [])
        if not antigas or len(antigas) != len(novas):
            continue
        # Um único evento por pista tem associação inequívoca. Em doubleheaders,
        # só associa pela ordem quando as duas temporadas têm a mesma quantidade.
        pares = (
            [(antigas[0], novas[0])]
            if len(antigas) == 1
            else list(zip(ordenar(antigas), ordenar(novas)))
        )
        for antiga, atual in pares:
            # Dá identidade única a cada cartão do doubleheader para que a
            # rotina compartilhada não confunda as duas etapas do mesmo oval.
            antiga["nome"] = atual.get("nome") or atual.get("nomeEvento") or ""
            corrida_atual_pendente = (
                len(atual.get("sessoes", [])) == 1
                and str(atual["sessoes"][0].get("nome") or "").strip().casefold() == "corrida"
            )
            if corrida_atual_pendente:
                # O cartão da IndyCar pode trazer só o dia da corrida, não o
                # início do fim de semana. Alinha a programação antiga à data
                # da corrida para manter treinos/classificação nos dias corretos.
                corridas_antigas = [
                    sessao for sessao in antiga.get("sessoes", [])
                    if isinstance(sessao, dict)
                    and re.fullmatch(
                        r"Corrida(?: [12])?", str(sessao.get("nome") or "").strip(),
                        flags=re.IGNORECASE,
                    )
                ]
                if corridas_antigas and corridas_antigas[-1].get("data"):
                    antiga["inicio"] = corridas_antigas[-1]["data"]
            if any(
                str(sessao.get("nome") or "").strip().casefold() == "corrida"
                for sessao in atual.get("sessoes", [])
                if isinstance(sessao, dict)
            ):
                for sessao in antiga.get("sessoes", []):
                    if isinstance(sessao, dict) and re.fullmatch(
                        r"Corrida(?: [12])?", str(sessao.get("nome") or "").strip(),
                        flags=re.IGNORECASE,
                    ):
                        sessao["nome"] = "Corrida"

    preservadas = preservar_sessoes_temporada_anterior(novo, anterior_ajustado)

    # As sessões recuperadas são acrescentadas ao calendário atual; reordena
    # pela data/hora e amplia o intervalo da etapa quando a programação antiga
    # revela dias anteriores ou posteriores ao cartão atual.
    for etapa in etapas_novas:
        def chave_sessao(sessao):
            try:
                data = datetime.strptime(str(sessao.get("data") or ""), "%d/%m/%Y")
            except ValueError:
                data = datetime.max
            try:
                horario = datetime.strptime(
                    str(sessao.get("horario") or ""), "%H:%M"
                ).time()
            except ValueError:
                from datetime import time
                horario = time.max
            return data, horario

        sessoes = etapa.get("sessoes", [])
        sessoes.sort(key=chave_sessao)
        datas = []
        for sessao in sessoes:
            try:
                datas.append(datetime.strptime(str(sessao.get("data") or ""), "%d/%m/%Y"))
            except ValueError:
                continue
        if datas:
            etapa["inicio"] = min(datas).strftime("%d/%m/%Y")
            etapa["fim"] = max(datas).strftime("%d/%m/%Y")

    return preservadas



def preservar_horarios_indycar_mesma_temporada(novo, anterior):
    """Preenche horários pendentes apenas para sessões ainda presentes na fonte.

    Na IndyCar, uma sessão ausente da página oficial não deve ser recriada pelo
    cache. A preservação fica restrita ao horário de uma sessão correspondente.
    """
    if str(novo.get("temporada", "")) != str((anterior or {}).get("temporada", "")):
        return 0

    def chave(etapa):
        return (
            str(etapa.get("nome") or etapa.get("nomeEvento") or "").strip().casefold(),
            str(etapa.get("circuito") or "").strip().casefold(),
            str(etapa.get("pais") or "").strip().casefold(),
        )

    antigas = {}
    for etapa in (anterior or {}).get("etapas", []):
        if isinstance(etapa, dict):
            antigas.setdefault(chave(etapa), []).append(etapa)

    preservadas = 0
    for etapa in novo.get("etapas", []):
        if not isinstance(etapa, dict):
            continue
        candidatas = antigas.get(chave(etapa), [])
        if len(candidatas) != 1:
            continue
        sessoes_antigas = {}
        for sessao in candidatas[0].get("sessoes", []):
            if isinstance(sessao, dict):
                sessoes_antigas.setdefault(
                    str(sessao.get("nome") or "").strip().casefold(), []
                ).append(sessao)

        ocorrencias = {}
        for sessao in etapa.get("sessoes", []):
            if not isinstance(sessao, dict):
                continue
            nome = str(sessao.get("nome") or "").strip().casefold()
            indice = ocorrencias.get(nome, 0)
            ocorrencias[nome] = indice + 1
            correspondentes = sessoes_antigas.get(nome, [])
            if indice >= len(correspondentes):
                continue
            horario = str(sessao.get("horario") or "").strip().casefold()
            horario_antigo = str(correspondentes[indice].get("horario") or "").strip()
            if horario in ("", "a confirmar", "tbc", "tba") and horario_antigo.casefold() not in (
                "", "a confirmar", "tbc", "tba"
            ):
                sessao["horario"] = horario_antigo
                sessao["provisorio"] = True
                if not sessao.get("data") and correspondentes[indice].get("data"):
                    sessao["data"] = correspondentes[indice]["data"]
                preservadas += 1
    return preservadas


def main():
    print("Consultando páginas oficiais da IndyCar...")
    try:
        cartoes = obter_cartoes_confirmados()
    except Exception as e:  # noqa: BLE001
        print("ERRO:", e)
        print("Nada foi alterado.")
        return 1

    print("Etapas encontradas:", len(cartoes))

    etapas = []
    for slug, cartao in cartoes.items():
        try:
            etapas.append(obter_etapa_confirmada(cartao))
            print("OK  ", slug)
        except Exception as e:  # noqa: BLE001
            print("ERRO", slug, "->", e)
            print("Nada foi alterado.")
            return 1

    etapas.sort(key=lambda e: e["_ordem"])
    saida = []
    for n, e in enumerate(etapas, start=1):
        e.pop("_ordem")
        e["etapa"] = n
        saida.append(
            {k: e[k] for k in ("etapa", "nome", "circuito", "local", "pais", "inicio", "fim", "sessoes")}
        )

    ano = next(iter(cartoes.values()))["ano"]
    novo = {"indice_confirmado": True, "temporada": ano, "categoria": "IndyCar", "etapas": saida}
    existente = ler_existente(SAIDA) or {}
    preservadas = preservar_sessoes_indycar_temporada_anterior(novo, existente)
    preservadas_mesma_temporada = preservar_horarios_indycar_mesma_temporada(novo, existente)
    print(f"Sessões provisórias recuperadas da temporada anterior: {preservadas}")
    print(f"Horários pendentes recuperados da mesma temporada: {preservadas_mesma_temporada}")
    if not gravar_se_mudou(SAIDA, novo):
        print("Sem mudanças no calendário.")
        return 0

    print("Calendário atualizado:", SAIDA)
    return 0


if __name__ == "__main__":
    sys.exit(main())