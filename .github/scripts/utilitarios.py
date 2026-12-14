"""Funções que vários atualizadores de calendário (atualizar_*.py) usam.

Ficam aqui para não repetir o mesmo código em cada script. As regras de cada fonte
(como ler a página, montar as etapas, validar) continuam em cada atualizador.
"""
import json
import os
import tempfile
import time
import urllib.request
from datetime import date, datetime

CABECALHOS_PAGINA = {"User-Agent": "Mozilla/5.0", "Accept-Language": "en-US,en;q=0.9"}
CABECALHOS_JSON = {"User-Agent": "Mozilla/5.0", "Accept": "application/json"}


def _baixar(url, cabecalhos, tentativas, converter):
    """Baixa e converte. Com mais de uma tentativa, espera 2 s, 4 s... entre elas."""
    ultimo = None
    for tentativa in range(tentativas):
        try:
            req = urllib.request.Request(url, headers=cabecalhos)
            with urllib.request.urlopen(req, timeout=30) as r:
                return converter(r.read())
        except Exception as erro:  # noqa: BLE001
            ultimo = erro
            if tentativa < tentativas - 1:
                time.sleep(2 * (tentativa + 1))
    raise ultimo


def baixar_texto(url, tentativas=1, cabecalhos=None):
    """Texto da página. Uma tentativa por padrão: o erro original sobe sem demora."""
    return _baixar(
        url,
        cabecalhos or CABECALHOS_PAGINA,
        tentativas,
        lambda b: b.decode("utf-8", errors="replace"),
    )


def baixar_json(url, tentativas=3, cabecalhos=None):
    """JSON de uma API, já convertido; permite identificar clientes com cabeçalho próprio."""
    return _baixar(
        url, cabecalhos or CABECALHOS_JSON, tentativas,
        lambda b: json.loads(b.decode("utf-8"))
    )


def obter_leitura_confirmada(obter, assinatura, fonte):
    """Faz duas leituras independentes e só devolve a segunda se a estrutura coincidir."""
    primeira = obter()
    segunda = obter()
    if assinatura(primeira) != assinatura(segunda):
        raise ValueError(f"{fonte}: a fonte retornou dados diferentes em leituras consecutivas")
    return segunda



def validar_cobertura_etapas_futuras(novo, existente, hoje, identidade):
    """Recusa índice da mesma temporada que omite uma etapa ainda não encerrada.

    Não usa quantidade mínima fixa: compara a cobertura com o calendário já
    publicado e só protege etapas cuja data final ainda não passou.
    """
    if str((novo or {}).get("temporada") or "") != str((existente or {}).get("temporada") or ""):
        return

    atuais = {
        identidade(etapa)
        for etapa in (novo or {}).get("etapas", [])
        if isinstance(etapa, dict)
    }
    for etapa in (existente or {}).get("etapas", []):
        if not isinstance(etapa, dict):
            continue
        fim = str(etapa.get("fim") or etapa.get("inicio") or "").strip()
        try:
            termina = datetime.strptime(fim, "%d/%m/%Y").date()
        except ValueError:
            # Sem data confiável não é possível provar que a etapa já terminou.
            termina = date.max
        if termina >= hoje and identidade(etapa) not in atuais:
            nome = etapa.get("nomeEvento") or etapa.get("circuito") or "etapa"
            raise ValueError(
                f"{(novo or {}).get('categoria', 'Calendário')}: índice omitiu "
                f"{nome}, ainda não encerrada; mantendo o calendário anterior"
            )


def parse_utc(texto):
    """'2026-03-06T10:30:00Z' -> datetime com fuso UTC."""
    return datetime.fromisoformat(texto.replace("Z", "+00:00"))


def localizar_evento_jsonld(html):
    """Extrai nome e endereço da localização do evento principal em JSON-LD."""
    import re

    blocos = re.findall(
        r'<script[^>]*application/ld\+json[^>]*>(.*?)</script>', html, flags=re.S
    )

    def procurar(dados):
        if isinstance(dados, dict):
            local = dados.get("location")
            if isinstance(local, dict) and dados.get("subEvent"):
                return local
            for valor in dados.values():
                encontrado = procurar(valor)
                if encontrado:
                    return encontrado
        elif isinstance(dados, list):
            for item in dados:
                encontrado = procurar(item)
                if encontrado:
                    return encontrado
        return None

    for bloco in blocos:
        try:
            dados = json.loads(bloco)
        except ValueError:
            continue
        local = procurar(dados)
        if local:
            endereco = local.get("address")
            if isinstance(endereco, dict):
                pais = endereco.get("addressCountry") or ""
                if isinstance(pais, dict):
                    pais = pais.get("name") or pais.get("identifier") or ""
                partes = [
                    str(endereco.get("addressLocality") or "").strip(),
                    str(endereco.get("addressRegion") or "").strip(),
                    str(pais).strip(),
                ]
                texto_endereco = ", ".join(parte for parte in partes if parte)
                if not pais:
                    texto_endereco = ""
            else:
                texto_endereco = str(endereco or "").strip() if isinstance(endereco, str) else ""
            return {
                "nome": str(local.get("name") or "").strip(),
                "endereco": texto_endereco,
            }
    return None


def formatar_data(d):
    """date -> 'dd/mm/aaaa', o formato dos JSONs do app."""
    return d.strftime("%d/%m/%Y")


def ler_existente(caminho):
    """JSON já gravado, ou None se não existir ou estiver ilegível."""
    try:
        return json.loads(caminho.read_text(encoding="utf-8"))
    except (OSError, ValueError):
        return None


def serializar(dados):
    return json.dumps(dados, ensure_ascii=False, indent=2) + "\n"


def total_de_sessoes(dados):
    return sum(len(e.get("sessoes", [])) for e in dados.get("etapas", []))


def gravar_se_mudou(caminho, dados):
    """Grava o JSON só se mudou, substituindo o arquivo atomicamente."""
    texto = serializar(dados)
    if caminho.exists() and caminho.read_text(encoding="utf-8") == texto:
        return False

    descritor, temporario = tempfile.mkstemp(
        prefix=f".{caminho.name}.", suffix=".tmp", dir=caminho.parent
    )
    try:
        with os.fdopen(descritor, "w", encoding="utf-8") as arquivo:
            arquivo.write(texto)
            arquivo.flush()
            os.fsync(arquivo.fileno())
        os.replace(temporario, caminho)
    finally:
        if os.path.exists(temporario):
            os.unlink(temporario)
    return True


def _chave_texto(valor):
    """Normaliza nomes de etapas para comparação sem depender de acentos ou caixa."""
    import re
    import unicodedata

    texto = unicodedata.normalize("NFKD", str(valor or ""))
    texto = "".join(c for c in texto if not unicodedata.combining(c))
    return re.sub(r"[^a-z0-9]+", " ", texto.casefold()).strip()


def _identidade_etapa(etapa):
    """Identidade estável da etapa; número da rodada não é suficiente entre temporadas."""
    nome = etapa.get("nomeEvento") or etapa.get("nome") or ""
    circuito = etapa.get("circuito") or ""
    pais = etapa.get("pais") or ""
    return _chave_texto(nome), _chave_texto(circuito), _chave_texto(pais)


def _data_calendario(texto):
    from datetime import datetime

    try:
        return datetime.strptime(str(texto), "%d/%m/%Y").date()
    except (TypeError, ValueError):
        return None

def temporada_encerrada(dados, hoje=None):
    """Só considera a temporada encerrada quando todas as etapas têm fim conhecido e passado.

    Uma fonte incompleta nunca provoca avanço prematuro para a próxima temporada.
    """
    from datetime import date

    if not isinstance(dados, dict) or not isinstance(dados.get("etapas"), list):
        return False
    etapas = [etapa for etapa in dados["etapas"] if isinstance(etapa, dict)]
    if not etapas or len(etapas) != len(dados["etapas"]):
        return False
    finais = [_data_calendario(etapa.get("fim")) for etapa in etapas]
    if not all(finais):
        return False
    hoje = hoje or date.today()
    return max(finais) < hoje




def preservar_sessoes_mesma_temporada(novo, anterior):
    """Preserva sessões e etapas já conhecidas quando a fonte atual as omite.

    Só atua na mesma temporada. Associa eventos por identidade, nome ou circuito,
    sem misturar doubleheaders; eventos antigos sem correspondência são mantidos
    como provisórios. Horários atuais confirmados sempre prevalecem.
    """
    from copy import deepcopy
    from datetime import date, datetime, timedelta

    etapas_novas = novo.get("etapas") if isinstance(novo, dict) else None
    etapas_antigas = anterior.get("etapas") if isinstance(anterior, dict) else None
    if not isinstance(etapas_novas, list) or not isinstance(etapas_antigas, list):
        return 0
    if str(novo.get("temporada", "")) != str(anterior.get("temporada", "")):
        return 0

    novas_originais = [etapa for etapa in etapas_novas if isinstance(etapa, dict)]
    antigas = [etapa for etapa in etapas_antigas if isinstance(etapa, dict)]

    def circuito_pais(etapa):
        _, circuito, pais = _identidade_etapa(etapa)
        return circuito, pais

    def nome_pais(etapa):
        nome, _, pais = _identidade_etapa(etapa)
        return nome, pais

    def data_inicio(etapa):
        data = _data_calendario(etapa.get("inicio"))
        if data:
            return data
        datas = [
            _data_calendario(sessao.get("data"))
            for sessao in etapa.get("sessoes", [])
            if isinstance(sessao, dict)
        ]
        datas = [item for item in datas if item is not None]
        return min(datas) if datas else None

    # Primeiro associa nomes/identidades exatos. Depois usa nome + país e,
    # por fim, circuito + país. Cada etapa antiga só pode ser usada uma vez.
    pares = {}
    usadas_antigas = set()

    def associar(nova, candidatas):
        candidatas = [
            (indice, antiga) for indice, antiga in candidatas
            if indice not in usadas_antigas
        ]
        if len(candidatas) == 1:
            indice, antiga = candidatas[0]
            pares[id(nova)] = antiga
            usadas_antigas.add(indice)
            return True

        data_nova = data_inicio(nova)
        if data_nova and candidatas:
            distancias = [
                (abs((data_inicio(antiga) - data_nova).days), indice, antiga)
                for indice, antiga in candidatas
                if data_inicio(antiga) is not None
            ]
            if distancias:
                distancias.sort(key=lambda item: item[0])
                if len(distancias) == 1 or distancias[0][0] < distancias[1][0]:
                    _, indice, antiga = distancias[0]
                    pares[id(nova)] = antiga
                    usadas_antigas.add(indice)
                    return True
        return False

    for nova in novas_originais:
        identidade = _identidade_etapa(nova)
        associar(
            nova,
            [
                (indice, antiga)
                for indice, antiga in enumerate(antigas)
                if _identidade_etapa(antiga) == identidade
            ],
        )

    for nova in novas_originais:
        if id(nova) in pares:
            continue
        nome, pais = nome_pais(nova)
        if nome and pais:
            associar(
                nova,
                [
                    (indice, antiga)
                    for indice, antiga in enumerate(antigas)
                    if nome_pais(antiga) == (nome, pais)
                ],
            )

    for nova in novas_originais:
        if id(nova) in pares:
            continue
        circuito, pais = circuito_pais(nova)
        if circuito and pais:
            associar(
                nova,
                [
                    (indice, antiga)
                    for indice, antiga in enumerate(antigas)
                    if circuito_pais(antiga) == (circuito, pais)
                ],
            )

    preservadas = 0
    for etapa in novas_originais:
        antiga_etapa = pares.get(id(etapa))
        if antiga_etapa is None:
            continue

        sessoes_atuais = etapa.get("sessoes")
        if not isinstance(sessoes_atuais, list):
            sessoes_atuais = []
            etapa["sessoes"] = sessoes_atuais

        # Mesmo dentro da temporada, a organização pode alterar datas.
        # Desloca sessões antigas preservadas pela diferença entre os inícios
        # das etapas, sem tocar nas datas que a fonte atual já publicou.
        inicio_anterior = data_inicio(antiga_etapa)
        inicio_atual = data_inicio(etapa)
        deslocamento = (
            inicio_atual - inicio_anterior
            if inicio_atual is not None and inicio_anterior is not None
            else timedelta(0)
        )
        por_nome = {}
        for sessao in sessoes_atuais:
            if isinstance(sessao, dict):
                por_nome.setdefault(_chave_texto(sessao.get("nome")), []).append(sessao)

        ocorrencias = {}
        for sessao_antiga in antiga_etapa.get("sessoes", []):
            if not isinstance(sessao_antiga, dict):
                continue
            chave = _chave_texto(sessao_antiga.get("nome"))
            if not chave:
                continue

            indice = ocorrencias.get(chave, 0)
            ocorrencias[chave] = indice + 1
            correspondentes = por_nome.get(chave, [])
            destino = correspondentes[indice] if indice < len(correspondentes) else None

            horario_antigo = str(sessao_antiga.get("horario") or "").strip()
            horario_atual = str(destino.get("horario") or "").strip() if destino else ""
            horario_pendente = horario_atual.casefold() in ("", "a confirmar", "tbc", "tba")

            if destino is not None:
                if horario_pendente and horario_antigo and horario_antigo.casefold() not in (
                    "a confirmar", "tbc", "tba"
                ):
                    destino["horario"] = horario_antigo
                    destino["provisorio"] = True
                    # O horário antigo é apenas provisório. Nunca substitua
                    # uma data já publicada pela fonte da temporada atual.
                    if not destino.get("data"):
                        data_antiga = _data_calendario(sessao_antiga.get("data"))
                        if data_antiga:
                            destino["data"] = (data_antiga + deslocamento).strftime("%d/%m/%Y")
                    preservadas += 1
                elif not destino.get("data"):
                    data_antiga = _data_calendario(sessao_antiga.get("data"))
                    if data_antiga:
                        destino["data"] = (data_antiga + deslocamento).strftime("%d/%m/%Y")
                continue

            copia = deepcopy(sessao_antiga)
            data_antiga = _data_calendario(copia.get("data"))
            if data_antiga:
                copia["data"] = (data_antiga + deslocamento).strftime("%d/%m/%Y")
            copia["provisorio"] = True
            sessoes_atuais.append(copia)
            por_nome.setdefault(chave, []).append(copia)
            preservadas += 1

        try:
            if sessoes_atuais and all(
                str(sessao.get("horario") or "").strip().casefold()
                not in ("", "a confirmar", "tbc", "tba")
                for sessao in sessoes_atuais if isinstance(sessao, dict)
            ):
                sessoes_atuais.sort(
                    key=lambda sessao: datetime.strptime(
                        sessao["data"] + " " + sessao["horario"], "%d/%m/%Y %H:%M"
                    )
                )
        except (KeyError, TypeError, ValueError):
            pass

        datas_sessoes = [
            _data_calendario(sessao.get("data"))
            for sessao in sessoes_atuais if isinstance(sessao, dict)
        ]
        datas_sessoes = [data for data in datas_sessoes if data is not None]
        inicio_etapa = _data_calendario(etapa.get("inicio"))
        fim_etapa = _data_calendario(etapa.get("fim"))
        if datas_sessoes:
            menor = min(datas_sessoes)
            maior = max(datas_sessoes)
            if inicio_etapa is None or menor < inicio_etapa:
                etapa["inicio"] = menor.strftime("%d/%m/%Y")
            if fim_etapa is None or maior > fim_etapa:
                etapa["fim"] = maior.strftime("%d/%m/%Y")

    # Etapas ausentes na resposta atual não são descartadas. Elas permanecem
    # provisórias até a fonte voltar a publicá-las ou a temporada mudar.
    for indice, antiga in enumerate(antigas):
        if indice in usadas_antigas:
            continue
        copia = deepcopy(antiga)
        copia["provisorio"] = True
        sessoes = copia.get("sessoes")
        if isinstance(sessoes, list):
            for sessao in sessoes:
                if isinstance(sessao, dict):
                    sessao["provisorio"] = True
            preservadas += len(sessoes)
        etapas_novas.append(copia)

    etapas_novas.sort(
        key=lambda etapa: (
            data_inicio(etapa) if isinstance(etapa, dict) and data_inicio(etapa)
            else date.max
        )
    )
    return preservadas


def preservar_sessoes_temporada_anterior(novo, anterior):
    """Completa sessões ainda sem horário usando a programação oficial anterior.

    As etapas são associadas por nome/circuito/país, nunca apenas pelo número.
    Datas atuais são mantidas; para sessões adicionadas, o dia é deslocado pela
    diferença entre o início das duas etapas. Horários oficiais atuais sempre
    prevalecem. Dados copiados recebem 'provisorio': true e não viram fonte
    para outra troca de temporada.
    """
    from copy import deepcopy
    from datetime import timedelta

    etapas_novas = novo.get("etapas") if isinstance(novo, dict) else None
    etapas_antigas = anterior.get("etapas") if isinstance(anterior, dict) else None
    if not isinstance(etapas_novas, list) or not isinstance(etapas_antigas, list):
        return 0
    if str(novo.get("temporada", "")) == str(anterior.get("temporada", "")):
        return 0

    antigas_por_identidade = {}
    antigas_por_circuito = {}
    for etapa in etapas_antigas:
        if not isinstance(etapa, dict):
            continue
        sessoes = etapa.get("sessoes")
        if not isinstance(sessoes, list):
            continue
        # Nunca propaga um horário que já era provisório.
        oficiais = [
            s for s in sessoes
            if isinstance(s, dict)
            and not s.get("provisorio")
            and str(s.get("horario") or "").strip().casefold() not in
            ("", "a confirmar", "tbc", "tba")
        ]
        if not oficiais:
            continue
        nome, circuito, pais = _identidade_etapa(etapa)
        if not circuito or not pais:
            continue
        antigas_por_identidade.setdefault((nome, circuito, pais), []).append(etapa)
        antigas_por_circuito.setdefault((circuito, pais), []).append(etapa)

    atualizadas = 0
    for etapa in etapas_novas:
        if not isinstance(etapa, dict):
            continue
        nome, circuito, pais = _identidade_etapa(etapa)
        if not circuito or not pais:
            continue

        candidatas = antigas_por_identidade.get((nome, circuito, pais), [])
        if len(candidatas) != 1:
            candidatas = antigas_por_circuito.get((circuito, pais), [])
        if len(candidatas) != 1:
            continue
        anterior_etapa = candidatas[0]

        sessoes_atuais = etapa.get("sessoes")
        if not isinstance(sessoes_atuais, list):
            sessoes_atuais = []
            etapa["sessoes"] = sessoes_atuais

        inicio_anterior = _data_calendario(anterior_etapa.get("inicio"))
        inicio_atual = _data_calendario(etapa.get("inicio"))
        deslocamento = (
            (inicio_atual - inicio_anterior)
            if inicio_atual and inicio_anterior else timedelta(0)
        )

        por_nome = {}
        for sessao in sessoes_atuais:
            if isinstance(sessao, dict):
                por_nome.setdefault(_chave_texto(sessao.get("nome")), []).append(sessao)

        ocorrencias_usadas = {}
        for antiga in anterior_etapa.get("sessoes", []):
            if not isinstance(antiga, dict):
                continue
            horario = str(antiga.get("horario") or "").strip()
            if antiga.get("provisorio") or not horario or horario.casefold() in ("a confirmar", "tbc", "tba"):
                continue
            chave = _chave_texto(antiga.get("nome"))
            if not chave:
                continue

            # Associa a N-ésima sessão antiga com a N-ésima sessão atual de
            # mesmo nome. Usar sempre [0] fazia sessões repetidas disputarem
            # o mesmo destino e deixava as demais sem horário provisório.
            indice = ocorrencias_usadas.get(chave, 0)
            correspondentes = por_nome.get(chave, [])
            destino = correspondentes[indice] if indice < len(correspondentes) else None
            ocorrencias_usadas[chave] = indice + 1

            if destino is not None:
                horario_atual = str(destino.get("horario") or "").strip()
                if horario_atual and horario_atual.casefold() not in ("a confirmar", "tbc", "tba"):
                    continue
                destino["horario"] = horario
                if not destino.get("data"):
                    data_antiga = _data_calendario(antiga.get("data"))
                    if data_antiga:
                        destino["data"] = (data_antiga + deslocamento).strftime("%d/%m/%Y")
                destino["provisorio"] = True
                atualizadas += 1
                continue

            copia = deepcopy(antiga)
            data_antiga = _data_calendario(copia.get("data"))
            if data_antiga:
                copia["data"] = (data_antiga + deslocamento).strftime("%d/%m/%Y")
            copia["provisorio"] = True
            sessoes_atuais.append(copia)
            por_nome.setdefault(chave, []).append(copia)
            atualizadas += 1

    return atualizadas


def preservar_horarios_f1_mesma_temporada(novo, anterior):
    """Recupera sessões omitidas pela API sem substituir horários atuais da F1."""
    from copy import deepcopy

    def corridas(dados):
        return (
            dados.get("MRData", {})
            .get("RaceTable", {})
            .get("Races", [])
            if isinstance(dados, dict) else []
        )

    temporada_nova = str((novo.get("MRData", {}).get("RaceTable", {}) or {}).get("season", ""))
    temporada_antiga = str((anterior.get("MRData", {}).get("RaceTable", {}) or {}).get("season", ""))
    if not temporada_nova or temporada_nova != temporada_antiga:
        return 0

    def identidade(corrida):
        circuito = corrida.get("Circuit") or {}
        local = circuito.get("Location") or {}
        return (
            _chave_texto(circuito.get("circuitId")),
            _chave_texto(circuito.get("circuitName")),
            _chave_texto(local.get("country")),
        )

    antigas_por_id = {}
    antigas_por_nome = {}
    for corrida in corridas(anterior):
        circuito_id, circuito_nome, pais = identidade(corrida)
        if not pais or not (circuito_id or circuito_nome):
            continue
        antigas_por_id.setdefault((circuito_id, pais), []).append(corrida)
        antigas_por_nome.setdefault((circuito_nome, pais), []).append(corrida)

    campos = (
        "time", "FirstPractice", "SecondPractice", "ThirdPractice",
        "Qualifying", "SprintQualifying", "SprintShootout", "Sprint",
    )
    atualizadas = 0
    for corrida in corridas(novo):
        circuito_id, circuito_nome, pais = identidade(corrida)
        candidatas = antigas_por_id.get((circuito_id, pais), []) if circuito_id else []
        if len(candidatas) != 1:
            candidatas = antigas_por_nome.get((circuito_nome, pais), []) if circuito_nome else []
        if len(candidatas) != 1:
            continue
        antiga = candidatas[0]

        for campo in campos:
            valor_antigo = antiga.get(campo)
            if campo == "time":
                if corrida.get(campo) or corrida.get("time_provisorio"):
                    continue
                if not valor_antigo or antiga.get("time_provisorio"):
                    continue
                corrida[campo] = valor_antigo
                corrida["time_provisorio"] = True
                atualizadas += 1
                continue

            if not isinstance(valor_antigo, dict) or valor_antigo.get("provisorio"):
                continue
            if not valor_antigo.get("time"):
                continue
            valor_atual = corrida.get(campo)
            if isinstance(valor_atual, dict) and valor_atual.get("time"):
                continue
            copia = deepcopy(valor_antigo)
            if isinstance(valor_atual, dict) and valor_atual.get("date"):
                copia["date"] = valor_atual["date"]
            copia["provisorio"] = True
            corrida[campo] = copia
            atualizadas += 1

    def chave_corrida(corrida):
        circuito_id, circuito_nome, pais = identidade(corrida)
        return (circuito_id or circuito_nome, pais)

    corridas_novas = corridas(novo)
    chaves_novas = {chave_corrida(corrida) for corrida in corridas_novas}
    for antiga in corridas(anterior):
        circuito_id, circuito_nome, pais = identidade(antiga)
        chave_antiga = chave_corrida(antiga)
        if not pais or not (circuito_id or circuito_nome) or chave_antiga in chaves_novas:
            continue
        copia = deepcopy(antiga)
        copia["provisorio"] = True
        if copia.get("time"):
            copia["time_provisorio"] = True
        for campo in campos:
            sessao = copia.get(campo)
            if isinstance(sessao, dict):
                sessao["provisorio"] = True
        corridas_novas.append(copia)
        chaves_novas.add(chave_antiga)
        atualizadas += 1

    corridas_novas.sort(key=lambda corrida: str(corrida.get("date") or "9999-12-31"))
    return atualizadas


def preservar_horarios_f1_temporada_anterior(novo, anterior):
    """Preserva horários de sessões da F1 por circuito quando a API ainda não os publicou."""
    from copy import deepcopy
    from datetime import date

    def corridas(dados):
        return (
            dados.get("MRData", {})
            .get("RaceTable", {})
            .get("Races", [])
            if isinstance(dados, dict) else []
        )

    temporada_nova = str((novo.get("MRData", {}).get("RaceTable", {}) or {}).get("season", ""))
    temporada_antiga = str((anterior.get("MRData", {}).get("RaceTable", {}) or {}).get("season", ""))
    if temporada_nova and temporada_nova == temporada_antiga:
        return 0

    def identidade(corrida):
        circuito = corrida.get("Circuit") or {}
        local = circuito.get("Location") or {}
        return (
            _chave_texto(circuito.get("circuitId")),
            _chave_texto(circuito.get("circuitName")),
            _chave_texto(local.get("country")),
        )

    antigas_por_id = {}
    antigas_por_nome = {}
    for corrida in corridas(anterior):
        circuito_id, circuito_nome, pais = identidade(corrida)
        if not pais or not (circuito_id or circuito_nome):
            continue
        antigas_por_id.setdefault((circuito_id, pais), []).append(corrida)
        antigas_por_nome.setdefault((circuito_nome, pais), []).append(corrida)

    atualizadas = 0
    for corrida in corridas(novo):
        circuito_id, circuito_nome, pais = identidade(corrida)
        candidatas = antigas_por_id.get((circuito_id, pais), []) if circuito_id else []
        if len(candidatas) != 1:
            candidatas = antigas_por_nome.get((circuito_nome, pais), []) if circuito_nome else []
        if len(candidatas) != 1:
            continue
        antiga = candidatas[0]

        try:
            deslocamento = (
                date.fromisoformat(corrida["date"]) - date.fromisoformat(antiga["date"])
            )
        except (KeyError, TypeError, ValueError):
            deslocamento = None

        for campo in ("time", "FirstPractice", "SecondPractice", "ThirdPractice",
                      "Qualifying", "SprintQualifying", "SprintShootout", "Sprint"):
            valor_antigo = antiga.get(campo)
            if campo == "time":
                if corrida.get(campo):
                    continue
                if not valor_antigo or antiga.get("time_provisorio"):
                    continue
                corrida[campo] = valor_antigo
                corrida["time_provisorio"] = True
                atualizadas += 1
                continue

            if not isinstance(valor_antigo, dict) or valor_antigo.get("provisorio"):
                continue
            valor_atual = corrida.get(campo)
            if isinstance(valor_atual, dict) and valor_atual.get("time"):
                continue
            copia = deepcopy(valor_antigo)
            if deslocamento and copia.get("date"):
                try:
                    copia["date"] = (
                        date.fromisoformat(copia["date"]) + deslocamento
                    ).isoformat()
                except ValueError:
                    pass
            copia["provisorio"] = True
            corrida[campo] = copia
            atualizadas += 1

    return atualizadas
