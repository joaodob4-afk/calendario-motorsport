"""Atualiza os calendários NASCAR usando os feeds oficiais por série.

Cup possui endpoint próprio. O'Reilly e Truck compartilham o feed
geral e são separados pelas chaves series_2 e series_3.
"""
import re
import sys
from datetime import datetime, timezone
from pathlib import Path
from zoneinfo import ZoneInfo

sys.path.insert(0, str(Path(__file__).resolve().parent))
from utilitarios import (baixar_json, formatar_data, gravar_se_mudou, ler_existente, preservar_sessoes_mesma_temporada, preservar_sessoes_temporada_anterior)  # noqa: E402

BASE = "https://cf.nascar.com/cacher"
BRASILIA = ZoneInfo("America/Sao_Paulo")
SERIES = {
    1: ("NASCAR Cup Series", "nascar_cup_calendar.json"),
    2: ("NASCAR O'Reilly Auto Parts Series", "nascar_xfinity_calendar.json"),
    3: ("NASCAR Craftsman Truck Series", "nascar_truck_calendar.json"),
}
PAISES_POR_PISTA = {
    "autódromo hermanos rodríguez": "México",
    "autodromo hermanos rodriguez": "México",
    "circuit gilles villeneuve": "Canadá",
    "canadian tire motorsport park": "Canadá",
}


def converter_instante(valor):
    """Interpreta horários sem fuso como UTC e converte para Brasília."""
    if not valor:
        raise ValueError("Horário de sessão ausente")
    instante = datetime.fromisoformat(str(valor).replace("Z", "+00:00"))
    if instante.tzinfo is None:
        instante = instante.replace(tzinfo=timezone.utc)
    return instante.astimezone(BRASILIA)


def _chave_data(data):
    dia, mes, ano = data.split("/")
    return (ano, mes, dia)


def _chave_sessao(sessao):
    return (_chave_data(sessao["data"]), sessao["horario"])


def nome_sessao(evento, tipo):
    """Usa o nome explícito da sessão quando o feed o fornece.

    Alguns fins de semana mantêm no campo schedule atividades como Practice e
    Qualifying mesmo quando run_type vem inconsistente como 3. Só classifica
    como Corrida quando o nome do run não identifica outra sessão.
    """
    nome = str(evento or "").strip()
    normalizado = nome.casefold()

    if normalizado.startswith(("practice", "treino", "warm-up", "warm up")):
        return nome
    if normalizado.startswith(("qualifying", "classificação", "classificacao")):
        return nome
    if tipo == 3:
        return "Corrida"
    if tipo == 2:
        return nome or "Classificação"
    return nome or "Treino"


def eh_sessao_de_pista(nome):
    """Aceita apenas treino, classificação e corrida; exclui atividades de paddock."""
    normalizado = " ".join(str(nome or "").strip().casefold().split())
    return bool(re.fullmatch(
        r"(?:practice(?:\s+\d+)?(?:\s*\(impound\))?|"
        r"practice\s*/\s*qualifying|"
        r"qualifying(?:\s*\(impound\))?|"
        r"qualifying\s+race\s+\d+|race(?:\s+\d+)?|"
        r"treino(?:\s+livre)?(?:\s+\d+)?|"
        r"classifica(?:ção|cao)(?:\s+\d+)?|corrida(?:\s+\d+)?)",
        normalizado,
    ))


def filtrar_sessoes_de_pista(dados):
    """Copia o calendário existente sem atividades que não são sessões de pista."""
    from copy import deepcopy

    filtrado = deepcopy(dados or {})
    for etapa in filtrado.get("etapas", []):
        if not isinstance(etapa, dict):
            continue
        etapa["sessoes"] = [
            sessao for sessao in etapa.get("sessoes", [])
            if isinstance(sessao, dict) and eh_sessao_de_pista(sessao.get("nome"))
        ]
    return filtrado


def agenda_tem_horarios_duplicados(agenda):
    """Detecta sessões distintas publicadas para o mesmo instante no mesmo evento."""
    vistos = set()
    for item in agenda or []:
        if not isinstance(item, dict):
            continue
        try:
            if item.get("run_type") is None and not item.get("event_name"):
                continue
            instante = converter_instante(item.get("start_time_utc") or item.get("start_time"))
        except (TypeError, ValueError):
            continue
        if instante in vistos:
            return True
        vistos.add(instante)
    return False


def agenda_tem_sessoes_sem_horario(agenda):
    """Detecta atividades válidas que ainda não têm data/hora publicada."""
    for item in agenda or []:
        if not isinstance(item, dict):
            continue
        if item.get("run_type") is None and not item.get("event_name"):
            continue
        try:
            converter_instante(item.get("start_time_utc") or item.get("start_time"))
        except (TypeError, ValueError):
            return True
    return False


def obter_agenda_corrida(corrida, baixar):
    """Consulta o cronograma detalhado, mantendo inclusive sessões canceladas ou adiadas."""
    race_id = corrida.get("race_id")
    if not race_id:
        raise ValueError(f"{corrida.get('race_name', 'NASCAR')}: race_id ausente para conferir a agenda")

    url = f"https://feed.nascar.com/api/weekendschedule/{race_id}?v=1"
    agenda = baixar(url)
    if isinstance(agenda, dict):
        agenda = (
            agenda.get("weekend_schedule")
            or agenda.get("schedule")
            or agenda.get("data")
            or ([agenda] if agenda.get("event_name") else None)
        )
    if not isinstance(agenda, list) or not agenda:
        raise ValueError(f"NASCAR {race_id}: cronograma oficial detalhado vazio")

    agenda = [
        item for item in agenda
        if isinstance(item, dict)
        and (item.get("run_type") is not None or item.get("event_name"))
    ]
    if not agenda:
        raise ValueError(f"NASCAR {race_id}: nenhuma sessão válida no cronograma oficial")
    return agenda


def mesclar_agendas(schedule_basico, agenda_detalhada):
    """Usa horários detalhados sem perder sessões presentes no feed básico."""
    restantes = list(agenda_detalhada or [])
    resultado = []

    for sessao in schedule_basico or []:
        nome = str(sessao.get("event_name") or "").strip().casefold()
        tipo = str(sessao.get("run_type") or "")
        indice = next(
            (
                i for i, item in enumerate(restantes)
                if str(item.get("event_name") or "").strip().casefold() == nome
                and str(item.get("run_type") or "") == tipo
            ),
            None,
        )
        resultado.append(restantes.pop(indice) if indice is not None else sessao)

    resultado.extend(restantes)
    return resultado


def selecionar_corridas(resposta, series_id):
    """Seleciona somente a série pedida no formato real do feed NASCAR."""
    if isinstance(resposta, list):
        if series_id == 1:
            return resposta
        raise ValueError(f"Feed compartilhado inválido para a série {series_id}")

    if isinstance(resposta, dict):
        chave = f"series_{series_id}"
        for nome, corridas in resposta.items():
            if str(nome).casefold() == chave:
                if isinstance(corridas, list):
                    return corridas
                break

    raise ValueError(f"Feed NASCAR sem lista válida para series_{series_id}")


def extrair_temporada(temporada, series_id, resposta, agendas_por_corrida=None):
    """Converte a lista de corridas de uma única série em etapas do app."""
    categoria, _ = SERIES[series_id]
    corridas = selecionar_corridas(resposta, series_id)

    etapas = []
    for corrida in corridas:
        if not isinstance(corrida, dict):
            continue
        nome_evento = str(corrida.get("race_name") or "").strip()
        pista = str(corrida.get("track_name") or "").strip()
        if not nome_evento or not pista:
            continue

        sessoes = []
        agenda = (agendas_por_corrida or {}).get(corrida.get("race_id"))
        if agenda is None:
            agenda = corrida.get("schedule") or []
        for item in agenda:
            if not isinstance(item, dict):
                continue
            nome_original = str(item.get("event_name") or "").strip()
            try:
                tipo = int(item.get("run_type") or 0)
                # Se a fonte informa o nome, ele precisa corresponder a uma
                # sessão de pista. O run_type sozinho não transforma atividades
                # como "Drivers Report For Pre-Race" em uma corrida.
                nome_da_corrida = str(corrida.get("race_name") or "").strip()
                eh_prova_principal = (
                    tipo == 3
                    and nome_original.casefold() == nome_da_corrida.casefold()
                    and bool(nome_da_corrida)
                )
                if nome_original and not (
                    eh_sessao_de_pista(nome_original) or eh_prova_principal
                ):
                    continue
                if not nome_original and tipo not in (1, 2, 3):
                    continue
                instante = converter_instante(item.get("start_time_utc") or item.get("start_time"))
            except (TypeError, ValueError):
                continue
            sessoes.append({
                "_instante": instante,
                "nome": nome_sessao(nome_original, tipo),
                "data": formatar_data(instante),
                "horario": instante.strftime("%H:%M"),
            })

        if not sessoes:
            raise ValueError(
                f"{categoria}: {nome_evento} ({pista}) veio sem sessões no feed oficial"
            )
        sessoes.sort(key=lambda s: s["_instante"])
        inicio, fim = sessoes[0]["_instante"], sessoes[-1]["_instante"]

        pais = "Estados Unidos"
        pista_normalizada = pista.casefold()
        for trecho, pais_mapeado in PAISES_POR_PISTA.items():
            if trecho in pista_normalizada:
                pais = pais_mapeado
                break

        etapas.append({
            "_ordem": inicio,
            "etapa": 0,
            "nomeEvento": nome_evento,
            "circuito": pista,
            "pais": pais,
            "inicio": formatar_data(inicio),
            "fim": formatar_data(fim),
            "sessoes": [
                {k: v for k, v in sessao.items() if k != "_instante"}
                for sessao in sessoes
            ],
        })

    etapas.sort(key=lambda e: e["_ordem"])

    # Provas que o feed separa em várias corridas (ex.: os dois Duels de Daytona)
    # viram uma única etapa, para não repetir o evento nem inflar a numeração.
    unificadas = []
    for etapa in etapas:
        anterior = unificadas[-1] if unificadas else None
        if (
            anterior
            and anterior["nomeEvento"] == etapa["nomeEvento"]
            and anterior["circuito"] == etapa["circuito"]
            and anterior["inicio"] == etapa["inicio"]
        ):
            anterior["sessoes"].extend(etapa["sessoes"])
            anterior["sessoes"].sort(key=_chave_sessao)
            anterior["fim"] = max(anterior["fim"], etapa["fim"], key=_chave_data)
        else:
            unificadas.append(etapa)
    etapas = unificadas

    for indice, etapa in enumerate(etapas, 1):
        etapa["etapa"] = indice
        etapa.pop("_ordem", None)

    if not etapas:
        raise ValueError(f"Nenhuma etapa com sessões encontrada para {categoria}")
    return {"temporada": temporada, "categoria": categoria, "etapas": etapas}


def preservar_sessoes_publicadas_sem_agenda(dados, existente, nomes_eventos):
    """Mantém horários e sessões já publicados quando a agenda detalhada falha."""
    preservadas = 0
    antigos = (existente or {}).get("etapas", [])
    for etapa in dados.get("etapas", []):
        if etapa.get("nomeEvento") not in nomes_eventos:
            continue
        anterior = next(
            (
                item for item in antigos
                if item.get("nomeEvento") == etapa.get("nomeEvento")
                and item.get("circuito") == etapa.get("circuito")
            ),
            None,
        )
        if not anterior:
            continue

        restantes = [
            sessao for sessao in anterior.get("sessoes", [])
            if isinstance(sessao, dict) and eh_sessao_de_pista(sessao.get("nome"))
        ]
        # A fonte básica pode trazer alguns horários novos e outros ausentes
        # ou repetidos. Só reaproveita o cache nos casos realmente inconclusivos;
        # não deixa um horário antigo sobrescrever um horário atual válido.
        contagem_horarios = {}
        for atual in etapa.get("sessoes", []):
            try:
                datetime.strptime(
                    f"{atual.get('data', '')} {atual.get('horario', '')}",
                    "%d/%m/%Y %H:%M",
                )
            except (TypeError, ValueError):
                continue
            chave = _chave_sessao(atual)
            contagem_horarios[chave] = contagem_horarios.get(chave, 0) + 1
        horarios_duplicados = {
            chave for chave, quantidade in contagem_horarios.items()
            if quantidade > 1
        }

        sessoes = []
        for sessao in etapa.get("sessoes", []):
            indice = next(
                (
                    i for i, antiga in enumerate(restantes)
                    if antiga.get("nome") == sessao.get("nome")
                    and antiga.get("data") == sessao.get("data")
                ),
                None,
            )
            if indice is not None:
                antiga = restantes.pop(indice)
                horario_atual = str(sessao.get("horario") or "").strip()
                try:
                    datetime.strptime(
                        f"{sessao.get('data', '')} {horario_atual}",
                        "%d/%m/%Y %H:%M",
                    )
                    horario_atual_valido = True
                except (TypeError, ValueError):
                    horario_atual_valido = False

                horario_antigo = str(antiga.get("horario") or "").strip()
                try:
                    datetime.strptime(
                        f"{antiga.get('data', '')} {horario_antigo}",
                        "%d/%m/%Y %H:%M",
                    )
                    horario_antigo_valido = True
                except (TypeError, ValueError):
                    horario_antigo_valido = False

                precisa_reaproveitar = (
                    not horario_atual_valido
                    or _chave_sessao(sessao) in horarios_duplicados
                )
                if precisa_reaproveitar and horario_antigo_valido:
                    sessao["horario"] = horario_antigo
                    preservadas += 1
            sessoes.append(sessao)

        # Uma falha na fonte secundária não é motivo para apagar sessões
        # já conhecidas, inclusive atividades canceladas ou adiadas.
        sessoes.extend(restantes)
        # Horários provisórios ("A confirmar"), ausentes ou inválidos não podem
        # interromper a atualização. A ordenação é estável: sessões sem horário
        # ficam depois das confirmadas no mesmo dia e mantêm a ordem publicada.
        def chave_sessao(item):
            try:
                data = datetime.strptime(str(item.get("data", "")), "%d/%m/%Y").date()
            except (TypeError, ValueError):
                data = datetime.max.date()
            try:
                horario = datetime.strptime(str(item.get("horario", "")), "%H:%M").time()
            except (TypeError, ValueError):
                horario = datetime.max.time()
            return data, horario

        sessoes.sort(key=chave_sessao)
        etapa["sessoes"] = sessoes
        if sessoes:
            etapa["inicio"] = min(
                (item["data"] for item in sessoes), key=_chave_data
            )
            etapa["fim"] = max(
                (item["data"] for item in sessoes), key=_chave_data
            )
    return preservadas


def validar_sessoes_de_corrida(dados):
    """Impede publicar etapas sem prova, incluindo os Duels classificatórios de Daytona."""
    for etapa in dados.get("etapas", []):
        sessoes = etapa.get("sessoes") or []
        # Os Duels de Daytona são provas classificatórias e o feed os identifica
        # como "Qualifying Race 1/2", não como "Race". Não aceitar "Qualifying"
        # isoladamente: uma sessão de classificação comum não substitui a corrida.
        possui_prova = any(
            str(sessao.get("nome") or "").strip().casefold().startswith(
                ("corrida", "race", "qualifying race")
            )
            for sessao in sessoes
        )
        if not possui_prova:
            raise ValueError(
                f"{dados.get('categoria', 'NASCAR')}: {etapa.get('nomeEvento') or etapa.get('circuito')} "
                "sem sessão de corrida; atualização cancelada para preservar o calendário anterior"
            )


def atualizar(temporada=None, saida=None, baixar=baixar_json):
    temporada = temporada or datetime.now(timezone.utc).year
    saida = saida or Path("app/src/main/assets")
    url_cup = f"{BASE}/{temporada}/1/race_list_basic.json"
    url_compartilhada = f"{BASE}/{temporada}/race_list_basic.json"

    respostas = {
        1: baixar(url_cup),
        2: baixar(url_compartilhada),
    }
    respostas[3] = respostas[2]
    resultados = {}
    atualizacoes_pendentes = []

    for series_id, (categoria, arquivo) in SERIES.items():
        corridas = selecionar_corridas(respostas[series_id], series_id)
        agendas_por_corrida = {}
        eventos_com_agenda_incompleta = set()
        for corrida in corridas:
            if not isinstance(corrida, dict):
                continue
            agenda_basica = corrida.get("schedule") or []
            agenda_vazia = not agenda_basica
            precisa_agenda_detalhada = (
                agenda_vazia
                or agenda_tem_horarios_duplicados(agenda_basica)
                or agenda_tem_sessoes_sem_horario(agenda_basica)
            )
            if not precisa_agenda_detalhada:
                continue

            try:
                agenda = obter_agenda_corrida(corrida, baixar)
            except Exception as erro:  # noqa: BLE001
                if agenda_vazia:
                    # Sem agenda básica e sem a agenda detalhada, não há base
                    # segura para descartar esta prova ou publicar um calendário parcial.
                    raise ValueError(
                        f"{categoria}: agenda ausente para {corrida.get('race_name')}; "
                        "atualização cancelada para preservar o calendário anterior"
                    ) from erro
                print(
                    f"{categoria}: mantendo os horários e sessões já publicados "
                    f"para {corrida.get('race_name')} porque a agenda detalhada falhou ou está incompleta: {erro}"
                )
                eventos_com_agenda_incompleta.add(
                    str(corrida.get("race_name") or "").strip()
                )
                continue
            agenda_mesclada = mesclar_agendas(agenda_basica, agenda)
            agendas_por_corrida[corrida.get("race_id")] = agenda_mesclada
            if agenda_tem_sessoes_sem_horario(agenda_mesclada):
                eventos_com_agenda_incompleta.add(
                    str(corrida.get("race_name") or "").strip()
                )

        dados = extrair_temporada(
            temporada, series_id, respostas[series_id], agendas_por_corrida
        )
        caminho = saida / arquivo
        existente = ler_existente(caminho) or {}
        existente_de_pista = filtrar_sessoes_de_pista(existente)
        sessoes_reaproveitadas = preservar_sessoes_publicadas_sem_agenda(
            dados, existente_de_pista, eventos_com_agenda_incompleta
        )
        if sessoes_reaproveitadas:
            print(
                f"{categoria}: horários anteriores mantidos após falha da agenda detalhada: "
                f"{sessoes_reaproveitadas}"
            )
        preservadas_mesma = preservar_sessoes_mesma_temporada(dados, existente_de_pista)
        preservadas = preservar_sessoes_temporada_anterior(dados, existente_de_pista)
        # Só valida depois de reaproveitar sessões do cache atual e da temporada anterior.
        validar_sessoes_de_corrida(dados)
        print(
            f"{categoria}: sessões preservadas da temporada atual: {preservadas_mesma}; "
            f"provisórias da anterior: {preservadas}"
        )
        atualizacoes_pendentes.append((caminho, dados))
        resultados[categoria] = {"etapas": len(dados["etapas"])}

    # Só publica depois que as três séries foram montadas e validadas. Assim,
    # uma resposta parcial de Truck/Xfinity não deixa Cup atualizada isoladamente.
    for caminho, dados in atualizacoes_pendentes:
        resultados[dados["categoria"]]["alterado"] = gravar_se_mudou(caminho, dados)

    return resultados


if __name__ == "__main__":
    for categoria, resultado in atualizar().items():
        print(f"{categoria}: {resultado['etapas']} etapas; alterado={resultado['alterado']}")
