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
from utilitarios import (baixar_json, formatar_data, gravar_se_mudou, ler_existente, preservar_sessoes_mesma_temporada, temporada_encerrada, validar_cobertura_etapas_futuras)  # noqa: E402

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


def data_oficial_evento(corrida):
    """Lê a data do evento no próprio objeto do feed, mesmo sem sessões."""
    for campo in ("date_scheduled", "race_date"):
        valor = corrida.get(campo)
        if not valor:
            continue
        texto = str(valor).strip()
        if texto.startswith(("0001-01-01", "0000-00-00")):
            continue
        try:
            # A data NASCAR é uma data de calendário da etapa, não um horário
            # de sessão. Preservamos o dia informado sem conversão de fuso.
            return datetime.strptime(texto[:10], "%Y-%m-%d").replace(tzinfo=BRASILIA)
        except ValueError:
            continue
    return None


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
    """Copia apenas sessões de pista confirmadas do cache NASCAR.

    Horários provisórios podem ter sido transportados de outra temporada por
    versões antigas do atualizador. Eles não devem sobreviver à limpeza do cache.
    """
    from copy import deepcopy

    filtrado = deepcopy(dados or {})
    for etapa in filtrado.get("etapas", []):
        if not isinstance(etapa, dict):
            continue
        etapa["sessoes"] = [
            sessao for sessao in etapa.get("sessoes", [])
            if isinstance(sessao, dict)
            and eh_sessao_de_pista(sessao.get("nome"))
            and not sessao.get("provisorio")
        ]
    return filtrado


def remover_etapas_sem_sessoes(dados):
    """Remove etapas sem sessões válidas antes de publicar o calendário."""
    from copy import deepcopy

    filtrado = deepcopy(dados or {})
    etapas = [
        etapa for etapa in filtrado.get("etapas", [])
        if isinstance(etapa, dict)
        and isinstance(etapa.get("sessoes"), list)
        and len(etapa["sessoes"]) > 0
    ]
    for indice, etapa in enumerate(etapas, 1):
        etapa["etapa"] = indice
    filtrado["etapas"] = etapas
    return filtrado


def agenda_tem_sessoes_sem_horario(agenda):
    """Identifica sessões do feed principal que ainda não têm horário."""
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


def extrair_temporada(temporada, series_id, resposta):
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

        data_evento = data_oficial_evento(corrida)
        if not sessoes and data_evento is None:
            raise ValueError(
                f"{categoria}: {nome_evento} ({pista}) veio sem sessões e sem data oficial no feed"
            )
        sessoes.sort(key=lambda s: s["_instante"])
        if sessoes:
            inicio = sessoes[0]["_instante"]
            fim = max(sessoes[-1]["_instante"], data_evento) if data_evento else sessoes[-1]["_instante"]
        else:
            # A NASCAR já publicou a etapa, mas ainda não divulgou sessões.
            # A etapa entra no calendário com a data oficial e lista vazia.
            inicio = fim = data_evento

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
    """Recupera do cache sessões que o feed principal omitiu ou não conseguiu datar."""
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
                restantes.pop(indice)
            sessoes.append(sessao)

        # O feed principal pode omitir sessões já publicadas; não as apagamos
        # por causa de uma resposta incompleta.
        preservadas += len(restantes)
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
    """Exige data oficial para cada etapa, mas não exige sessões ainda não publicadas."""
    for etapa in dados.get("etapas", []):
        data = str(etapa.get("inicio") or etapa.get("fim") or "").strip()
        try:
            datetime.strptime(data, "%d/%m/%Y")
        except ValueError as erro:
            raise ValueError(
                f"{dados.get('categoria', 'NASCAR')}: "
                f"{etapa.get('nomeEvento') or etapa.get('circuito')} sem data oficial válida"
            ) from erro
        sessoes = etapa.get("sessoes")
        if not isinstance(sessoes, list):
            raise ValueError(
                f"{dados.get('categoria', 'NASCAR')}: "
                f"{etapa.get('nomeEvento') or etapa.get('circuito')} com lista de sessões inválida"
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
        eventos_com_agenda_incompleta = {
            str(corrida.get("race_name") or "").strip()
            for corrida in corridas
            if isinstance(corrida, dict)
            and agenda_tem_sessoes_sem_horario(corrida.get("schedule") or [])
        }

        # A API principal é a única fonte consultada. Se uma etapa vier sem
        # qualquer agenda válida, extrair_temporada interrompe a atualização
        # e os três calendários anteriores permanecem intactos.
        dados = extrair_temporada(temporada, series_id, respostas[series_id])
        caminho = saida / arquivo
        existente = ler_existente(caminho) or {}
        validar_cobertura_etapas_futuras(
            dados, existente, datetime.now(BRASILIA).date(),
            lambda etapa: (
                str(etapa.get("nomeEvento") or "").strip().casefold(),
                str(etapa.get("circuito") or "").strip().casefold(),
            ),
        )
        existente_de_pista = filtrar_sessoes_de_pista(existente)
        sessoes_reaproveitadas = preservar_sessoes_publicadas_sem_agenda(
            dados, existente_de_pista, eventos_com_agenda_incompleta
        )
        if sessoes_reaproveitadas:
            print(
                f"{categoria}: sessões recuperadas do cache após resposta incompleta do feed principal: "
                f"{sessoes_reaproveitadas}"
            )
        preservadas_mesma = preservar_sessoes_mesma_temporada(dados, existente_de_pista)
        # NASCAR não transporta sessões entre temporadas: calendários e horários
        # da nova temporada devem vir do feed oficial daquela própria temporada.
        preservadas = 0
        # Só publica etapas com ao menos uma sessão de pista válida.
        # Datas de etapas sem programação continuam sendo validadas acima,
        # mas não aparecem no aplicativo até a fonte disponibilizar sessões.
        etapas_sem_sessoes = len(dados.get("etapas", [])) - sum(
            1 for etapa in dados.get("etapas", [])
            if isinstance(etapa.get("sessoes"), list) and etapa["sessoes"]
        )
        dados = remover_etapas_sem_sessoes(dados)
        # Não troca um calendário completo da temporada atual por um calendário
        # futuro sem nenhuma sessão confirmada. Isso evita que a publicação
        # antecipada das datas da próxima temporada apague todas as etapas
        # concluídas antes de a programação nova estar disponível.
        temporada_existente = str(existente.get("temporada") or "")
        temporada_nova = str(dados.get("temporada") or "")
        if (
            not dados["etapas"]
            and existente.get("etapas")
            and temporada_existente
            and temporada_existente != temporada_nova
        ):
            raise ValueError(
                f"{categoria}: temporada {temporada_nova} ainda não possui "
                f"sessões confirmadas; mantendo o calendário {temporada_existente}"
            )
        validar_sessoes_de_corrida(dados)
        print(
            f"{categoria}: sessões preservadas da temporada atual: {preservadas_mesma}; "
            f"etapas sem sessões ocultadas: {etapas_sem_sessoes}"
        )
        atualizacoes_pendentes.append((caminho, dados))
        resultados[categoria] = {"etapas": len(dados["etapas"])}

    # Só publica depois que as três séries foram montadas e validadas. Assim,
    # uma resposta parcial de Truck/Xfinity não deixa Cup atualizada isoladamente.
    for caminho, dados in atualizacoes_pendentes:
        resultados[dados["categoria"]]["alterado"] = gravar_se_mudou(caminho, dados)

    return resultados


def main():
    ano_atual = datetime.now(timezone.utc).year
    pasta = Path("app/src/main/assets")
    cache_cup = ler_existente(pasta / SERIES[1][1]) or {}
    temporada_cache = int(cache_cup.get("temporada") or 0)

    # Um calendário futuro já publicado não pode regredir só porque o feed
    # dessa temporada está temporariamente incompleto. Tentamos atualizá-lo;
    # se falhar, atualizar() não publica nenhum dos três arquivos.
    if temporada_cache > ano_atual:
        try:
            resultados = atualizar(temporada_cache)
            print(f"Calendário NASCAR futuro mantido/atualizado: {temporada_cache}.")
        except Exception as erro:  # noqa: BLE001
            print(
                f"Feed NASCAR {temporada_cache} incompleto ({erro}); "
                "preservando os calendários futuros existentes."
            )
            return
    elif (
        temporada_cache == ano_atual
        and temporada_encerrada(cache_cup, datetime.now(timezone.utc).date())
    ):
        try:
            resultados = atualizar(ano_atual + 1)
            print(f"Temporada NASCAR avançada automaticamente para {ano_atual + 1}.")
        except Exception as erro:  # noqa: BLE001
            print(
                f"Calendário NASCAR {ano_atual + 1} ainda não está completo ({erro}); "
                f"mantendo {ano_atual}."
            )
            resultados = atualizar(ano_atual)
    else:
        resultados = atualizar(ano_atual)

    for categoria, resultado in resultados.items():
        print(f"{categoria}: {resultado['etapas']} etapas; alterado={resultado['alterado']}")


if __name__ == "__main__":
    try:
        main()
    except Exception as erro:  # noqa: BLE001
        print("ERRO:", erro)
        sys.exit(1)
