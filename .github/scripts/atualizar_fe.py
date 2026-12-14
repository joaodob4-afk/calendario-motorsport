"""Atualiza app/src/main/assets/fe_calendar.json a partir do site oficial da
Formula E (JSON-LD "ItemList" da pagina /en/calendar).

O índice oficial fornece as datas e as páginas de cada evento fornecem sessões.
Programações parciais são aproveitadas sem descartar sessões ainda pendentes.
"""
import json
import re
import sys
from datetime import date, datetime, timedelta
from html.parser import HTMLParser
from pathlib import Path
from zoneinfo import ZoneInfo
sys.path.insert(0, str(Path(__file__).resolve().parent))
from utilitarios import (baixar_texto as baixar, formatar_data as fmt, gravar_se_mudou, ler_existente, preservar_sessoes_mesma_temporada, preservar_sessoes_temporada_anterior)  # noqa: E402

URL = "https://www.fiaformulae.com/en/calendar"
SAIDA = Path("app/src/main/assets/fe_calendar.json")

PAISES = {
    "SA": "Arábia Saudita",
    "MX": "México",
    "US": "Estados Unidos",
    "BR": "Brasil",
    "DE": "Alemanha",
    "MC": "Mônaco",
    "GB": "Reino Unido",
    "NL": "Holanda",
    "ES": "Espanha",
    "CN": "China",
    "JP": "Japão",
    "IT": "Itália",
    "FR": "França",
    "PT": "Portugal",
    "AU": "Austrália",
    "KR": "Coreia do Sul",
    "IN": "Índia",
    "ID": "Indonésia",
    "AE": "Emirados Árabes Unidos",
    "CA": "Canadá",
    "HU": "Hungria",
    "BE": "Bélgica",
    "AT": "Áustria",
    "CH": "Suíça",
    "SE": "Suécia",
}

CIDADES = {
    "Mexico City": "Cidade do México",
    "Sao Paulo": "São Paulo",
    "Monaco": "Monte Carlo",
    "London": "Brands Hatch",
    "Shanghai": "Xangai",
    "Tokyo": "Tóquio",
    "Berlin": "Berlim",
}

# Páginas oficiais de evento publicam a programação completa (horário local da pista).
# O JSON do calendário geral continua sendo a fonte do índice e das datas.
SLUGS_POR_CIDADE = {
    "Cidade do México": "mexicocity",
    "Austin": "austin",
    "Miami": "miami",
    "São Paulo": "sao-paulo",
    "Sanya": "sanya",
    "Jeddah": "jeddah",
    "Monte Carlo": "monaco",
    "Berlim": "berlin",
    "Brands Hatch": "great-britain",
    "Zandvoort": "zandvoort",
    "Madrid": "madrid",
    "Xangai": "shanghai",
    "Tóquio": "tokyo",
}

FUSOS_POR_CIDADE = {
    "Cidade do México": "America/Mexico_City",
    "Austin": "America/Chicago",
    "Miami": "America/New_York",
    "São Paulo": "America/Sao_Paulo",
    "Sanya": "Asia/Shanghai",
    "Jeddah": "Asia/Riyadh",
    "Monte Carlo": "Europe/Monaco",
    "Berlim": "Europe/Berlin",
    "Brands Hatch": "Europe/London",
    "Zandvoort": "Europe/Amsterdam",
    "Madrid": "Europe/Madrid",
    "Xangai": "Asia/Shanghai",
    "Tóquio": "Asia/Tokyo",
}

MESES = {
    "jan": 1, "feb": 2, "mar": 3, "apr": 4, "may": 5, "jun": 6,
    "jul": 7, "aug": 8, "sep": 9, "oct": 10, "nov": 11, "dec": 12,
}


class _LeitorTabelas(HTMLParser):
    """Extrai cada tabela separadamente, sem misturar linhas entre tabelas."""

    def __init__(self):
        super().__init__()
        self.tabelas = []
        self.profundidade_tabela = 0
        self.tabela_atual = None
        self.linha = None
        self.celula = None

    def handle_starttag(self, tag, attrs):
        if tag == "table":
            if self.profundidade_tabela == 0:
                self.tabela_atual = []
            self.profundidade_tabela += 1
        elif self.profundidade_tabela == 1 and tag == "tr":
            self.linha = []
        elif self.profundidade_tabela == 1 and tag in ("td", "th") and self.linha is not None:
            self.celula = []

    def handle_data(self, data):
        if self.profundidade_tabela == 1 and self.celula is not None:
            self.celula.append(data)

    def handle_endtag(self, tag):
        if self.profundidade_tabela == 1 and tag in ("td", "th") and self.celula is not None:
            self.linha.append(" ".join(" ".join(self.celula).split()))
            self.celula = None
        elif self.profundidade_tabela == 1 and tag == "tr" and self.linha is not None:
            if self.linha:
                self.tabela_atual.append(self.linha)
            self.linha = None
        elif tag == "table" and self.profundidade_tabela:
            self.profundidade_tabela -= 1
            if self.profundidade_tabela == 0:
                if self.tabela_atual:
                    self.tabelas.append(self.tabela_atual)
                self.tabela_atual = None


def extrair_sessoes_evento(html, ano, fuso_local, rodadas, data_inicio=None, data_fim=None):
    """Lê a programação oficial e associa cada corrida à rodada correspondente."""
    if isinstance(rodadas, int):
        rodadas = [rodadas]
    rodadas = list(rodadas)
    if not rodadas:
        raise ValueError("Nenhuma rodada informada para a programação")

    leitor = _LeitorTabelas()
    leitor.feed(html)
    tabela_programacao = None
    for tabela in leitor.tabelas:
        if any(
            any("session" in celula.casefold() for celula in linha)
            and any("date" in celula.casefold() for celula in linha)
            and any("track time" in celula.casefold() for celula in linha)
            for linha in tabela
        ):
            tabela_programacao = tabela
            break
    if tabela_programacao is None:
        raise ValueError("Tabela oficial de sessões não encontrada")

    sessoes = []
    corridas_encontradas = 0
    encontrou_cabecalho = False

    for linha in tabela_programacao:
        normalizada = [celula.casefold() for celula in linha]
        if not encontrou_cabecalho:
            if (
                any("session" in celula for celula in normalizada)
                and any("date" in celula for celula in normalizada)
                and any("track time" in celula for celula in normalizada)
            ):
                encontrou_cabecalho = True
            continue

        if len(linha) < 3:
            continue

        nome, texto_data, texto_hora = linha[0], linha[1], linha[2]
        data_match = re.search(
            r"\b(?:mon|tue|wed|thu|fri|sat|sun)\s+(\d{1,2})\s+([a-z]{3})\b",
            texto_data,
            flags=re.I,
        )
        hora_match = re.search(r"\b(\d{1,2}):(\d{2})\b", texto_hora)
        if not data_match or not hora_match:
            continue

        mes = MESES.get(data_match.group(2).casefold())
        if mes is None:
            continue
        data_local = date(ano, mes, int(data_match.group(1)))
        if data_inicio is not None and data_local < data_inicio:
            raise ValueError(
                f"Sessão fora do intervalo da etapa: {data_local} antes de {data_inicio}"
            )
        if data_fim is not None and data_local > data_fim:
            raise ValueError(
                f"Sessão fora do intervalo da etapa: {data_local} depois de {data_fim}"
            )
        hora_local = datetime.strptime(
            f"{hora_match.group(1)}:{hora_match.group(2)}", "%H:%M"
        ).time()
        instante = datetime.combine(
            data_local, hora_local, tzinfo=ZoneInfo(fuso_local)
        ).astimezone(ZoneInfo("America/Sao_Paulo"))

        # A fonte oficial já publicou a corrida como "E Prix" (sem hífen).
        # Remove espaços e pontuação para aceitar as variações equivalentes:
        # Race, E Prix, E-Prix e E-Prix Unleashed.
        nome_normalizado = re.sub(r"[^a-z0-9]+", "", nome.casefold())
        if nome_normalizado in ("race", "eprix", "eprixunleashed"):
            if corridas_encontradas >= len(rodadas):
                raise ValueError("Programação contém mais corridas que rodadas no calendário")
            rodada = rodadas[corridas_encontradas]
            if nome_normalizado == "eprixunleashed":
                nome_exibicao = f"E-Prix Unleashed (Rodada {rodada})"
            else:
                nome_exibicao = f"Corrida (Rodada {rodada})"
            corridas_encontradas += 1
        elif nome_normalizado.startswith("practice"):
            sufixo = nome[len("Practice"):].strip()
            nome_exibicao = "Treino Livre" + (f" {sufixo}" if sufixo else "")
        elif nome_normalizado == "qualifying":
            nome_exibicao = "Classificação"
        else:
            nome_exibicao = nome

        sessoes.append({
            "nome": nome_exibicao,
            "data": fmt(instante.date()),
            "horario": instante.strftime("%H:%M"),
        })

    if corridas_encontradas == 0:
        raise ValueError("Nenhuma corrida encontrada na programação oficial")
    if corridas_encontradas > len(rodadas):
        raise ValueError("Programação contém mais corridas que rodadas no calendário")
    sessoes.sort(key=lambda sessao: (
        datetime.strptime(sessao["data"] + " " + sessao["horario"], "%d/%m/%Y %H:%M")
    ))
    return sessoes



class _LeitorTexto(HTMLParser):
    """Extrai texto visível para localizar as datas oficiais de cada rodada."""

    def __init__(self):
        super().__init__()
        self.partes = []

    def handle_data(self, data):
        texto = " ".join(data.split())
        if texto:
            self.partes.append(texto)


MESES_COMPLETOS = {
    "january": 1, "february": 2, "march": 3, "april": 4,
    "may": 5, "june": 6, "july": 7, "august": 8,
    "september": 9, "october": 10, "november": 11, "december": 12,
}


def extrair_datas_rodadas(html, ano):
    """Lê datas dos títulos oficiais 'Round N, DD Month YYYY'."""
    leitor = _LeitorTexto()
    leitor.feed(html)
    texto = " ".join(leitor.partes)
    datas = {}
    padrao = re.compile(
        r"Round\s+(\d+)\s*,?\s+(\d{1,2})\s+([A-Za-z]+)\s+(\d{4})",
        re.I,
    )
    for match in padrao.finditer(texto):
        rodada, dia, mes_nome, ano_texto = match.groups()
        mes = MESES_COMPLETOS.get(mes_nome.casefold())
        ano_data = int(ano_texto)
        if mes is None or ano_data != ano:
            continue
        datas[int(rodada)] = date(ano_data, mes, int(dia))
    return datas


def extrair_datas_calendario_visiveis(html):
    """Lê as datas exibidas no índice oficial (ex.: 'R05 · 03 April 2027').

    O JSON-LD pode ficar desatualizado após uma alteração do calendário.
    Quando a página apresenta todas as rodadas, as datas visíveis prevalecem.
    """
    leitor = _LeitorTexto()
    leitor.feed(html)
    texto = " ".join(leitor.partes)
    padrao = re.compile(
        r"\bR\s*0*(\d{1,2})\s*[·•]\s*(\d{1,2})\s+"
        r"([A-Za-z]+)\s+(\d{4})\b",
        re.I,
    )
    datas = {}
    for match in padrao.finditer(texto):
        rodada, dia, mes_nome, ano_texto = match.groups()
        mes = MESES_COMPLETOS.get(mes_nome.casefold())
        if mes is None:
            continue
        data_evento = date(int(ano_texto), mes, int(dia))
        numero = int(rodada)
        if numero in datas and datas[numero] != data_evento:
            raise ValueError(
                f"Índice oficial apresenta datas conflitantes para a rodada R{numero}"
            )
        datas[numero] = data_evento
    return datas


def preencher_sessoes_etapa(etapa, baixar_html=baixar):
    """Atualiza as sessões de uma etapa usando sua página oficial."""
    cidade = etapa["circuito"]
    slug = SLUGS_POR_CIDADE.get(cidade)
    fuso = FUSOS_POR_CIDADE.get(cidade)
    if not slug or not fuso:
        print(f"Página/fuso da etapa ainda não mapeado: {cidade}")
        return False

    url = f"https://www.fiaformulae.com/en/{slug}"
    try:
        html = baixar_html(url)
        rodadas = [
            int(match.group(1))
            for sessao in etapa["sessoes"]
            if (match := re.search(r"Rodada\s+(\d+)", sessao["nome"], re.I))
        ]
        if not rodadas:
            raise ValueError("Número da rodada não encontrado no calendário")
        ano = datetime.strptime(etapa["inicio"], "%d/%m/%Y").year
        datas_rodadas = extrair_datas_rodadas(html, ano)
        datas_rodadas_etapa = {
            rodada: datas_rodadas[rodada]
            for rodada in rodadas
            if rodada in datas_rodadas
        }
        if datas_rodadas_etapa:
            data_inicio = min(datas_rodadas_etapa.values()) - timedelta(days=1)
            data_fim = max(datas_rodadas_etapa.values()) + timedelta(days=1)
        else:
            inicio_indice = datetime.strptime(etapa["inicio"], "%d/%m/%Y").date()
            fim_indice = datetime.strptime(etapa["fim"], "%d/%m/%Y").date()
            # O índice pode diferir por um dia; essa margem é aplicada à data
            # local da pista, antes da conversão para Brasília.
            data_inicio = inicio_indice - timedelta(days=1)
            data_fim = fim_indice + timedelta(days=1)
        sessoes = extrair_sessoes_evento(
            html, ano, fuso, rodadas, data_inicio=data_inicio, data_fim=data_fim
        )

        # Mantém como pendentes as corridas da rodada dupla que ainda não
        # aparecem na página oficial, atualizando a data pelo título da rodada.
        rodadas_encontradas = {
            int(match.group(1))
            for sessao in sessoes
            if (match := re.search(r"Rodada\s+(\d+)", sessao["nome"], re.I))
        }
        sessoes_existentes = etapa.get("sessoes", [])
        for rodada in rodadas:
            if rodada in rodadas_encontradas:
                continue
            pendente = next(
                (
                    dict(sessao) for sessao in sessoes_existentes
                    if (match := re.search(r"Rodada\s+(\d+)", sessao.get("nome", ""), re.I))
                    and int(match.group(1)) == rodada
                ),
                None,
            )
            if pendente is None:
                pendente = {
                    "nome": f"Corrida (Rodada {rodada})",
                    "data": fmt(datas_rodadas_etapa[rodada]) if rodada in datas_rodadas_etapa else etapa["fim"],
                    "horario": "A confirmar",
                }
            elif rodada in datas_rodadas_etapa:
                pendente["data"] = fmt(datas_rodadas_etapa[rodada])
                pendente["horario"] = "A confirmar"
            sessoes.append(pendente)

        sessoes.sort(
            key=lambda sessao: datetime.strptime(sessao["data"], "%d/%m/%Y")
        )
        etapa["sessoes"] = sessoes

        # Quando a página informa as datas das rodadas, elas prevalecem sobre
        # datas antigas do índice. Sem esses títulos, mantém a regra anterior:
        # amplia o intervalo apenas se a conversão de fuso exigir.
        if all(rodada in datas_rodadas_etapa for rodada in rodadas):
            dias_evento = [datas_rodadas_etapa[rodada] for rodada in rodadas]
            etapa["inicio"] = fmt(min(dias_evento))
            etapa["fim"] = fmt(max(dias_evento))
        else:
            dias_sessoes = [
                datetime.strptime(sessao["data"], "%d/%m/%Y").date()
                for sessao in sessoes
            ]
            inicio_atual = datetime.strptime(etapa["inicio"], "%d/%m/%Y").date()
            fim_atual = datetime.strptime(etapa["fim"], "%d/%m/%Y").date()
            if min(dias_sessoes) < inicio_atual:
                etapa["inicio"] = fmt(min(dias_sessoes))
            if max(dias_sessoes) > fim_atual:
                etapa["fim"] = fmt(max(dias_sessoes))

        print(f"Sessões oficiais encontradas para {cidade}: {len(sessoes)}")
        for sessao in sessoes:
            print(f"  {sessao['data']} {sessao['horario']} - {sessao['nome']}")
        return True
    except Exception as erro:  # noqa: BLE001
        print(f"Sessões de {cidade} ainda não disponíveis: {erro}")
        return False


def etapa_ativa_ou_futura(etapa, hoje):
    """Inclui eventos em andamento até o último dia publicado no calendário."""
    inicio = datetime.strptime(etapa["inicio"], "%d/%m/%Y").date()
    fim = datetime.strptime(etapa.get("fim") or etapa["inicio"], "%d/%m/%Y").date()
    return fim >= hoje and inicio <= fim


def preencher_sessoes_eventos(etapas, hoje=None, baixar_html=baixar):
    """Consulta eventos em andamento e futuros, sem parar em etapas sem horários."""
    hoje = hoje or date.today()
    futuras = [
        etapa for etapa in etapas
        if etapa_ativa_ou_futura(etapa, hoje)
    ]
    if not futuras:
        print("Não há eventos futuros para consultar sessões.")
        return False

    atualizadas = 0
    for etapa in futuras:
        if preencher_sessoes_etapa(etapa, baixar_html=baixar_html):
            atualizadas += 1

    print(f"Etapas com programação oficial atualizada: {atualizadas}/{len(futuras)}")
    return atualizadas > 0


def preencher_sessoes_proximo_evento(etapas, hoje=None, baixar_html=baixar):
    """Compatibilidade: atualiza somente a próxima etapa."""
    hoje = hoje or date.today()
    proximas = [
        etapa for etapa in etapas
        if etapa_ativa_ou_futura(etapa, hoje)
    ]
    if not proximas:
        print("Não há próximo evento para consultar sessões.")
        return False

    proxima = min(
        proximas,
        key=lambda etapa: datetime.strptime(etapa["inicio"], "%d/%m/%Y").date(),
    )
    return preencher_sessoes_etapa(proxima, baixar_html=baixar_html)



def lista_do_calendario(html):
    """Localiza ItemList em JSON-LD raiz, lista ou dentro de @graph."""
    blocos = re.findall(
        r'<script[^>]*application/ld\+json[^>]*>(.*?)</script>', html, flags=re.S
    )

    def procurar(dados):
        if isinstance(dados, list):
            for item in dados:
                resultado = procurar(item)
                if resultado is not None:
                    return resultado
        elif isinstance(dados, dict):
            elementos = dados.get("itemListElement")
            if isinstance(elementos, list) and elementos:
                return dados
            grafo = dados.get("@graph")
            if isinstance(grafo, (dict, list)):
                return procurar(grafo)
        return None

    for bloco in blocos:
        try:
            dados = json.loads(bloco)
        except ValueError:
            continue
        resultado = procurar(dados)
        if resultado is not None:
            return resultado
    raise ValueError("ItemList do calendário não encontrado")
def extrair_rodadas(dados):
    rodadas = []
    numeros_vistos = set()
    for el in dados["itemListElement"]:
        item = el.get("item") if isinstance(el, dict) else None
        if not isinstance(item, dict):
            raise ValueError("Item de rodada ausente ou inválido")

        nome = item.get("name")
        m = re.match(r"R(\d+)\s+(.+?)\s+E-Prix", nome or "")
        if not m:
            raise ValueError(f"Nome de rodada inesperado: {nome!r}")

        numero = int(m.group(1))
        if numero in numeros_vistos:
            raise ValueError(f"Rodada duplicada na fonte oficial: R{numero}")
        numeros_vistos.add(numero)

        endereco = (item.get("location") or {}).get("address") or {}
        cidade = m.group(2).strip()
        pais_codigo = endereco.get("addressCountry", "")
        pais = PAISES.get(pais_codigo, pais_codigo)
        if not pais:
            raise ValueError(f"País ausente na rodada R{numero}: {nome!r}")

        try:
            data_evento = date.fromisoformat(item["startDate"])
        except (KeyError, TypeError, ValueError) as erro:
            raise ValueError(f"Data inválida na rodada R{numero}: {item.get('startDate')!r}") from erro

        rodadas.append(
            {
                "rodada": numero,
                "cidade": CIDADES.get(cidade, cidade),
                "pais": pais,
                "data": data_evento,
            }
        )

    rodadas.sort(key=lambda r: (r["data"], r["rodada"]))
    return rodadas


def extrair_rodadas_confirmadas(html):
    """Combina o índice estruturado com as datas atuais exibidas na página oficial."""
    rodadas = extrair_rodadas(lista_do_calendario(html))
    datas_visiveis = extrair_datas_calendario_visiveis(html)
    numeros = {rodada["rodada"] for rodada in rodadas}

    # Só substitui em lote quando a página apresenta todas as rodadas do índice.
    # Isso evita misturar uma leitura visível parcial com datas antigas do JSON-LD.
    if numeros and numeros.issubset(datas_visiveis):
        for rodada in rodadas:
            rodada["data"] = datas_visiveis[rodada["rodada"]]
    elif datas_visiveis:
        print(
            "Datas visíveis do calendário incompletas; "
            "mantendo as datas do JSON-LD nesta leitura."
        )
    return rodadas


def obter_rodadas_confirmadas():
    """Confirma o índice oficial em duas leituras antes de substituir o calendário."""
    primeira = extrair_rodadas_confirmadas(baixar(URL))
    segunda = extrair_rodadas_confirmadas(baixar(URL))
    if primeira != segunda:
        raise ValueError("Índice oficial mudou entre leituras; atualização cancelada")
    return segunda




def url_artigo_circuitos(rodadas):
    """Monta o endereço do artigo oficial da temporada para obter a coluna Circuit."""
    anos = sorted({rodada["data"].year for rodada in rodadas})
    if not anos:
        raise ValueError("Não há datas para identificar a temporada dos circuitos")
    # As temporadas da Fórmula E atravessam dois anos (ex.: 2026/27).
    # Se o índice omitir temporariamente a etapa de dezembro, inferimos o ano inicial.
    ano_inicio = anos[0] if len(anos) > 1 else anos[0] - 1
    ano_fim = anos[-1]
    numero_temporada = ano_inicio - 2013
    if numero_temporada < 1:
        raise ValueError("Ano inválido para identificar a temporada da Fórmula E")
    sufixo = f"{ano_inicio}{ano_fim % 100:02d}"
    return (
        "https://www.fiaformulae.com/en/news/races/"
        f"season-{numero_temporada}-calendar-where-will-formula-e-be-racing-in-{sufixo}"
    )


def extrair_nomes_circuitos(html):
    """Extrai a coluna Circuit do quadro oficial e associa cada nome às rodadas."""
    leitor = _LeitorTabelas()
    leitor.feed(html)
    for tabela in leitor.tabelas:
        cabecalho = next(
            (
                [celula.casefold().strip() for celula in linha]
                for linha in tabela
                if any("round" in celula.casefold() for celula in linha)
                and any("circuit" in celula.casefold() for celula in linha)
            ),
            None,
        )
        if cabecalho is None:
            continue

        indice_rodadas = next(i for i, valor in enumerate(cabecalho) if "round" in valor)
        indice_circuito = next(i for i, valor in enumerate(cabecalho) if "circuit" in valor)
        nomes = {}
        for linha in tabela:
            if len(linha) <= max(indice_rodadas, indice_circuito):
                continue
            numeros = [int(valor) for valor in re.findall(r"\d+", linha[indice_rodadas])]
            nome_circuito = linha[indice_circuito].strip()
            if not numeros or not nome_circuito:
                continue
            for numero in numeros:
                anterior = nomes.get(numero)
                if anterior and anterior != nome_circuito:
                    raise ValueError(
                        f"A fonte oficial apresenta circuitos conflitantes para a rodada {numero}"
                    )
                nomes[numero] = nome_circuito
        if nomes:
            return nomes
    raise ValueError("Tabela oficial de circuitos não encontrada")


def nomes_circuitos_anteriores(existente):
    """Recupera nomes já publicados, indexando-os pelas rodadas das sessões."""
    nomes = {}
    for etapa in (existente or {}).get("etapas", []):
        nome = (etapa.get("nome_circuito") or "").strip()
        if not nome:
            continue
        for sessao in etapa.get("sessoes", []):
            match = re.search(r"Rodada\s+(\d+)", sessao.get("nome", ""), re.I)
            if match:
                nomes[int(match.group(1))] = nome
    return nomes


def aplicar_nomes_circuitos(rodadas, nomes_oficiais, existente=None, temporada=None):
    """Aplica nomes oficiais por rodada e preserva nomes somente da mesma temporada."""
    mesma_temporada = (
        existente
        and temporada
        and existente.get("temporada") == temporada
    )
    anteriores = nomes_circuitos_anteriores(existente) if mesma_temporada else {}
    for rodada in rodadas:
        rodada["nome_circuito"] = (
            nomes_oficiais.get(rodada["rodada"])
            or anteriores.get(rodada["rodada"])
            or ""
        )



def agrupar_etapas(rodadas):
    """Rodadas seguidas na mesma cidade (até 3 dias) viram uma etapa."""
    grupos = []
    for r in rodadas:
        if (
            grupos
            and grupos[-1][-1]["cidade"] == r["cidade"]
            and (r["data"] - grupos[-1][-1]["data"]).days <= 3
        ):
            grupos[-1].append(r)
        else:
            grupos.append([r])
    return grupos


def rotulo_temporada(rodadas):
    """Monta o rótulo a partir dos anos presentes nas datas da fonte oficial."""
    anos = sorted({r["data"].year for r in rodadas})
    if not anos:
        raise ValueError("Não há datas para determinar a temporada")
    if len(anos) == 1:
        return str(anos[0])
    return f"{anos[0]}/{anos[-1] % 100:02d}"


def montar(grupos):
    etapas = []
    for n, g in enumerate(grupos, start=1):
        etapas.append(
            {
                "etapa": n,
                "circuito": g[0]["cidade"],
                "nome_circuito": next(
                    (r["nome_circuito"] for r in g if r.get("nome_circuito")), ""
                ),
                "pais": g[0]["pais"],
                "inicio": fmt(g[0]["data"]),
                "fim": fmt(g[-1]["data"]),
                "sessoes": [
                    {
                        "nome": f"Corrida (Rodada {r['rodada']})",
                        "data": fmt(r["data"]),
                        "horario": "A confirmar",
                    }
                    for r in g
                ],
            }
        )
    return etapas



def main():
    print("Consultando calendário oficial da Fórmula E...")
    try:
        rodadas = obter_rodadas_confirmadas()
    except Exception as e:
        print("ERRO:", e)
        print("Nada foi alterado.")
        return 1

    print("Rodadas encontradas na fonte oficial:", len(rodadas))

    # A fonte oficial define a quantidade: não fixamos um mínimo nem comparamos
    # com a temporada anterior, pois inclusões e remoções podem ser legítimas.
    if not rodadas:
        print("ERRO: a fonte não forneceu nenhuma rodada. Nada foi alterado.")
        return 1

    existente = ler_existente(SAIDA) or {}
    temporada_atual = rotulo_temporada(rodadas)
    try:
        url_circuitos = url_artigo_circuitos(rodadas)
        nomes_oficiais = extrair_nomes_circuitos(baixar(url_circuitos))
        aplicar_nomes_circuitos(rodadas, nomes_oficiais, existente, temporada_atual)
        print(f"Nomes oficiais de circuitos encontrados: {len(nomes_oficiais)} rodadas")
    except Exception as erro:  # noqa: BLE001
        print(f"Nomes oficiais de circuitos indisponíveis nesta execução: {erro}")
        aplicar_nomes_circuitos(rodadas, {}, existente, temporada_atual)

    etapas = montar(agrupar_etapas(rodadas))
    preencher_sessoes_eventos(etapas)
    for e in etapas:
        print(f"  {e['etapa']:>2}  {e['circuito']} ({e['pais']})  {e['inicio']} a {e['fim']}")

    novo = {"indice_confirmado": True, "temporada": temporada_atual, "categoria": "Formula E", "etapas": etapas}
    preservadas_mesma = preservar_sessoes_mesma_temporada(novo, existente, deslocar_datas=True)
    preservadas_anteriores = preservar_sessoes_temporada_anterior(novo, existente)
    print(
        f"Sessões preservadas da temporada atual: {preservadas_mesma}; "
        f"provisórias da anterior: {preservadas_anteriores}"
    )
    if not gravar_se_mudou(SAIDA, novo):
        print("Sem mudanças no calendário.")
        return 0

    print("Calendário atualizado:", SAIDA)
    return 0


if __name__ == "__main__":
    sys.exit(main())