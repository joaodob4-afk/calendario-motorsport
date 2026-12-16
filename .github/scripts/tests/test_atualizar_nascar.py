import sys
import tempfile
import unittest
from datetime import date, datetime, timedelta, timezone
from unittest.mock import patch
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))

import atualizar_nascar as nascar

from atualizar_nascar import (
    extrair_temporada, converter_instante, selecionar_corridas, atualizar,
    preservar_sessoes_publicadas_sem_agenda
)


def corrida(nome, pista, sessoes, race_id=1, date_scheduled=None):
    resultado = {"race_id": race_id, "race_name": nome, "track_name": pista, "schedule": sessoes}
    if date_scheduled is not None:
        resultado["date_scheduled"] = date_scheduled
    return resultado


def sessao(nome, tipo, hora):
    return {"event_name": nome, "run_type": tipo, "start_time_utc": hora}


class AtualizarNascarTest(unittest.TestCase):
    def setUp(self):
        self.cup = [
            corrida("Daytona 500", "Daytona International Speedway", [
                sessao("Practice 1", 1, "2026-02-11T15:00:00Z"),
                sessao("Qualifying", 2, "2026-02-12T18:00:00Z"),
                sessao("Race", 3, "2026-02-15T18:30:00Z"),
            ]),
        ]
        self.xfinity = [
            corrida("United Rentals 300", "Daytona International Speedway", [
                sessao("Practice", 1, "2026-02-13T15:00:00Z"),
                sessao("Race", 3, "2026-02-14T17:00:00Z"),
            ]),
        ]
        self.truck = [
            corrida("Fresh From Florida 250", "Daytona International Speedway", [
                sessao("Practice", 1, "2026-02-12T15:00:00Z"),
                sessao("Race", 3, "2026-02-13T19:00:00Z"),
            ]),
            corrida("North Carolina Education Lottery 200", "Charlotte Motor Speedway", [
                sessao("Practice", 1, "2026-05-22T20:30:00Z"),
                sessao("Qualifying", 2, "2026-05-22T21:35:00Z"),
                sessao("Race", 3, "2026-05-24T14:00:00Z"),
            ]),
        ]
        self.feed_compartilhado = {
            "Series_2": self.xfinity,
            "series_3": self.truck,
        }

    def test_cache_de_preservacao_descarta_atividades_que_nao_sao_sessoes(self):
        import atualizar_nascar
        existente = {
            "temporada": 2026,
            "etapas": [{
                "sessoes": [
                    {"nome": "Practice 1", "data": "11/02/2026", "horario": "12:00"},
                    {"nome": "Garage Hours", "data": "11/02/2026", "horario": "08:00"},
                    {"nome": "Drivers Report For Pre-Race", "data": "15/02/2026", "horario": "14:00"},
                    {"nome": "Qualifying", "data": "12/02/2026", "horario": "15:00"},
                    {"nome": "Corrida", "data": "15/02/2026", "horario": "15:30"},
                    {"nome": "Practice 2", "data": "12/02/2026", "horario": "16:00", "provisorio": True},
                ],
            }],
        }

        filtrado = atualizar_nascar.filtrar_sessoes_de_pista(existente)

        self.assertEqual(
            [s["nome"] for s in filtrado["etapas"][0]["sessoes"]],
            ["Practice 1", "Qualifying", "Corrida"],
        )
        # O calendário original não é mutado; só a cópia usada na preservação muda.
        self.assertEqual(len(existente["etapas"][0]["sessoes"]), 6)

    def test_publica_apenas_treino_classificacao_e_corrida(self):
        agenda = [
            sessao("Practice 1", 1, "2026-02-11T15:00:00Z"),
            sessao("Qualifying (Impound)", 2, "2026-02-12T18:00:00Z"),
            sessao("Qualifying Race 1", 3, "2026-02-12T20:00:00Z"),
            sessao("Race", 3, "2026-02-15T18:30:00Z"),
            sessao("Garage Hours", 0, "2026-02-11T10:00:00Z"),
            sessao("Drivers Report For Pre-Race", 3, "2026-02-15T17:00:00Z"),
            sessao("Driver Introductions", 0, "2026-02-15T18:00:00Z"),
            sessao("Autograph Session", 0, "2026-02-14T12:00:00Z"),
        ]
        dados = extrair_temporada(
            2026, 1, [corrida("Daytona 500", "Daytona International Speedway", agenda)]
        )
        nomes = [item["nome"] for item in dados["etapas"][0]["sessoes"]]
        self.assertEqual(
            nomes,
            ["Practice 1", "Qualifying (Impound)", "Qualifying Race 1", "Corrida"],
        )

    def test_nome_de_atividade_nao_vira_corrida_por_run_type(self):
        agenda = [
            sessao("Drivers Report For Pre-Race", 3, "2026-02-15T17:00:00Z"),
            sessao("Driver Introductions", 3, "2026-02-15T18:00:00Z"),
        ]
        with self.assertRaisesRegex(ValueError, "veio sem sessões"):
            extrair_temporada(
                2026, 1, [corrida("Daytona 500", "Daytona International Speedway", agenda)]
            )

    def test_preserva_nome_oficial_e_sessoes_da_corrida(self):
        dados = extrair_temporada(2026, 1, self.cup)
        etapa = dados["etapas"][0]
        self.assertEqual(etapa["nomeEvento"], "Daytona 500")
        self.assertEqual([s["nome"] for s in etapa["sessoes"]],
                         ["Practice 1", "Qualifying", "Corrida"])
        self.assertEqual(etapa["inicio"], "11/02/2026")
        self.assertEqual(etapa["fim"], "15/02/2026")

    def test_separa_xfinity_e_truck_do_feed_compartilhado(self):
        xfinity = extrair_temporada(2026, 2, self.feed_compartilhado)
        truck = extrair_temporada(2026, 3, self.feed_compartilhado)
        self.assertEqual(
            [e["nomeEvento"] for e in xfinity["etapas"]],
            ["United Rentals 300"]
        )
        self.assertEqual(
            [e["nomeEvento"] for e in truck["etapas"]],
            ["Fresh From Florida 250", "North Carolina Education Lottery 200"]
        )

    def test_nome_explicito_da_sessao_tem_prioridade_sobre_run_type_inconsistente(self):
        etapas = [corrida("North Carolina Education Lottery 200", "Charlotte Motor Speedway", [
            sessao("Practice", 3, "2026-05-22T23:00:00Z"),
            sessao("Qualifying", 3, "2026-05-24T02:00:00Z"),
            sessao("North Carolina Education Lottery 200", 3, "2026-05-24T14:00:00Z"),
        ])]

        dados = extrair_temporada(2026, 3, {"series_3": etapas})

        self.assertEqual(
            [item["nome"] for item in dados["etapas"][0]["sessoes"]],
            ["Practice", "Qualifying", "Corrida"]
        )

    def test_feed_sem_chave_da_serie_e_rejeitado(self):
        with self.assertRaises(ValueError):
            selecionar_corridas({"Series_2": self.xfinity}, 3)

    def test_feed_cup_compartilhado_aceita_lista_direta(self):
        self.assertEqual(selecionar_corridas(self.cup, 1), self.cup)

    def test_pista_fora_dos_eua_tem_pais_correto(self):
        canada = [corrida("Canadian race", "Circuit Gilles Villeneuve", [
            sessao("Race", 3, "2026-08-01T18:00:00Z")])]
        mexico = [corrida("Mexico race", "Autódromo Hermanos Rodríguez", [
            sessao("Race", 3, "2026-06-01T18:00:00Z")])]
        self.assertEqual(extrair_temporada(2026, 1, canada)["etapas"][0]["pais"], "Canadá")
        self.assertEqual(extrair_temporada(2026, 1, mexico)["etapas"][0]["pais"], "México")

    def test_horario_utc_e_convertido_para_brasilia(self):
        self.assertEqual(
            converter_instante("2026-02-15T18:30:00Z").strftime("%H:%M"),
            "15:30"
        )

    def test_resposta_vazia_nao_gera_calendario_invalido(self):
        with self.assertRaises(ValueError):
            extrair_temporada(2026, 1, [])

    def test_etapa_com_data_oficial_e_sem_agenda_e_publicada_sem_sessoes(self):
        sem_agenda = [corrida(
            "Etapa sem agenda", "Pista teste", [],
            date_scheduled="2027-03-14T00:00:00"
        )]

        dados = extrair_temporada(2027, 1, sem_agenda)

        self.assertEqual(len(dados["etapas"]), 1)
        etapa = dados["etapas"][0]
        self.assertEqual(etapa["inicio"], "14/03/2027")
        self.assertEqual(etapa["fim"], "14/03/2027")
        self.assertEqual(etapa["sessoes"], [])

    def test_atualizador_remove_etapas_sem_sessoes_e_reenumera_as_demais(self):
        cup = [
            corrida("Etapa sem agenda", "Pista A", [],
                    date_scheduled="2027-02-07T00:00:00"),
            corrida("Etapa com treino", "Pista B", [
                sessao("Practice", 1, "2027-02-13T15:00:00Z"),
            ], date_scheduled="2027-02-13T00:00:00"),
            corrida("Etapa sem sessões válidas", "Pista C", [
                sessao("Garage Hours", 0, "2027-02-14T10:00:00Z"),
            ], date_scheduled="2027-02-14T00:00:00"),
        ]
        respostas = {
            "https://cf.nascar.com/cacher/2027/1/race_list_basic.json": cup,
            "https://cf.nascar.com/cacher/2027/race_list_basic.json": {
                "series_2": self.xfinity,
                "series_3": self.truck,
            },
        }

        with tempfile.TemporaryDirectory() as pasta:
            atualizar(2027, Path(pasta), lambda url: respostas[url])
            salvo = __import__("json").loads(
                (Path(pasta) / "nascar_cup_calendar.json").read_text(encoding="utf-8")
            )

        self.assertEqual([e["nomeEvento"] for e in salvo["etapas"]], ["Etapa com treino"])
        self.assertEqual(salvo["etapas"][0]["etapa"], 1)
        self.assertEqual([s["nome"] for s in salvo["etapas"][0]["sessoes"]], ["Practice"])

    def test_todas_as_etapas_sem_sessoes_publicam_calendario_vazio(self):
        respostas = {
            "https://cf.nascar.com/cacher/2027/1/race_list_basic.json": [
                corrida("Daytona 500", "Daytona International Speedway", [],
                        date_scheduled="2027-02-21T00:00:00"),
            ],
            "https://cf.nascar.com/cacher/2027/race_list_basic.json": {
                "series_2": [corrida("O'Reilly Daytona", "Daytona International Speedway", [],
                                     date_scheduled="2027-02-20T00:00:00")],
                "series_3": [corrida("Truck Daytona", "Daytona International Speedway", [],
                                     date_scheduled="2027-02-19T00:00:00")],
            },
        }

        with tempfile.TemporaryDirectory() as pasta:
            resultado = atualizar(2027, Path(pasta), lambda url: respostas[url])
            for arquivo in (
                "nascar_cup_calendar.json",
                "nascar_xfinity_calendar.json",
                "nascar_truck_calendar.json",
            ):
                salvo = __import__("json").loads(
                    (Path(pasta) / arquivo).read_text(encoding="utf-8")
                )
                self.assertEqual(salvo["etapas"], [])
            self.assertEqual(
                [item["etapas"] for item in resultado.values()],
                [0, 0, 0],
            )

    def test_preserva_sessoes_omitidas_na_mesma_temporada(self):
        cup = [corrida("Daytona 500", "Daytona International Speedway", [
            sessao("Race", 3, "2026-02-15T18:30:00Z"),
        ])]
        respostas = {
            "https://cf.nascar.com/cacher/2026/1/race_list_basic.json": cup,
            "https://cf.nascar.com/cacher/2026/race_list_basic.json": self.feed_compartilhado,
        }
        anterior = {
            "temporada": 2026,
            "etapas": [{
                "nomeEvento": "Daytona 500",
                "circuito": "Daytona International Speedway",
                "pais": "Estados Unidos",
                "inicio": "11/02/2026",
                "fim": "15/02/2026",
                "sessoes": [
                    {"nome": "Practice 1", "data": "11/02/2026", "horario": "12:00"},
                    {"nome": "Qualifying", "data": "12/02/2026", "horario": "15:00"},
                    {"nome": "Corrida", "data": "15/02/2026", "horario": "15:30"},
                ],
            }],
        }

        with tempfile.TemporaryDirectory() as pasta:
            caminho = Path(pasta) / "nascar_cup_calendar.json"
            caminho.write_text(__import__("json").dumps(anterior), encoding="utf-8")
            atualizar(2026, Path(pasta), lambda url: respostas[url])
            salvo = __import__("json").loads(caminho.read_text(encoding="utf-8"))

        sessoes = salvo["etapas"][0]["sessoes"]
        self.assertEqual(
            [(s["nome"], s["data"], s["horario"]) for s in sessoes],
            [
                ("Practice 1", "11/02/2026", "12:00"),
                ("Qualifying", "12/02/2026", "15:00"),
                ("Corrida", "15/02/2026", "15:30"),
            ],
        )
        self.assertTrue(all(s.get("provisorio") for s in sessoes[:2]))

    def test_falha_de_agenda_vazia_nao_publica_calendarios_parciais(self):
        cup = self.cup
        truck = [
            self.truck[0],
            corrida("Etapa Truck sem agenda", "Charlotte Motor Speedway", [], race_id=987),
        ]
        feed = {"series_2": self.xfinity, "series_3": truck}
        respostas = {
            "https://cf.nascar.com/cacher/2026/1/race_list_basic.json": cup,
            "https://cf.nascar.com/cacher/2026/race_list_basic.json": feed,
        }

        def baixar(url):
            if url.endswith("/987?v=1"):
                raise ValueError("agenda detalhada indisponível")
            return respostas[url]

        with tempfile.TemporaryDirectory() as pasta:
            diretorio = Path(pasta)
            originais = {}
            for arquivo in (
                "nascar_cup_calendar.json",
                "nascar_xfinity_calendar.json",
                "nascar_truck_calendar.json",
            ):
                caminho = diretorio / arquivo
                original = '{"marcador": "nao alterar"}'
                caminho.write_text(original, encoding="utf-8")
                originais[arquivo] = original

            with self.assertRaisesRegex(ValueError, "Etapa Truck sem agenda"):
                atualizar(2026, diretorio, baixar)

            for arquivo, original in originais.items():
                self.assertEqual(
                    (diretorio / arquivo).read_text(encoding="utf-8"),
                    original,
                )

    def test_atualizacao_aceita_sessoes_parciais_sem_inventar_corrida(self):
        cup = [corrida("Etapa incompleta", "Pista de teste", [
            sessao("Practice", 1, "2026-05-30T21:40:00Z"),
            sessao("Qualifying", 2, "2026-05-30T22:40:00Z"),
        ], date_scheduled="2026-05-31T00:00:00")]
        respostas = {
            "https://cf.nascar.com/cacher/2026/1/race_list_basic.json": cup,
            "https://cf.nascar.com/cacher/2026/race_list_basic.json": self.feed_compartilhado,
        }

        with tempfile.TemporaryDirectory() as pasta:
            resultado = atualizar(2026, Path(pasta), lambda url: respostas[url])
            salvo = __import__("json").loads(
                (Path(pasta) / "nascar_cup_calendar.json").read_text(encoding="utf-8")
            )

        etapa = salvo["etapas"][0]
        self.assertEqual([s["nome"] for s in etapa["sessoes"]], ["Practice", "Qualifying"])
        self.assertNotIn("Corrida", [s["nome"] for s in etapa["sessoes"]])
        self.assertEqual(etapa["fim"], "31/05/2026")
        self.assertEqual(resultado["NASCAR Cup Series"]["etapas"], 1)

    def test_validacao_aceita_etapa_sem_sessoes_com_data_oficial(self):
        import atualizar_nascar
        atualizar_nascar.validar_sessoes_de_corrida({
            "categoria": "NASCAR Cup Series",
            "etapas": [{
                "nomeEvento": "Daytona 500",
                "inicio": "21/02/2027",
                "fim": "21/02/2027",
                "sessoes": [],
            }],
        })

    def test_validacao_recusa_etapa_sem_data_oficial(self):
        import atualizar_nascar
        with self.assertRaisesRegex(ValueError, "sem data oficial válida"):
            atualizar_nascar.validar_sessoes_de_corrida({
                "categoria": "NASCAR Cup Series",
                "etapas": [{
                    "nomeEvento": "Etapa sem data",
                    "sessoes": [],
                }],
            })

    def test_validacao_aceita_duels_como_corridas_classificatorias(self):
        import atualizar_nascar
        atualizar_nascar.validar_sessoes_de_corrida({
            "categoria": "NASCAR Cup Series",
            "etapas": [{
                "nomeEvento": "America 250 Florida Duel at DAYTONA",
                "inicio": "12/02/2026",
                "fim": "12/02/2026",
                "sessoes": [
                    {"nome": "Qualifying Race 1", "data": "12/02/2026", "horario": "21:00"},
                    {"nome": "Qualifying Race 2", "data": "12/02/2026", "horario": "22:45"},
                ],
            }],
        })

    def test_classificacao_sem_corrida_ainda_e_programacao_parcial_valida(self):
        import atualizar_nascar
        atualizar_nascar.validar_sessoes_de_corrida({
            "categoria": "NASCAR Cup Series",
            "etapas": [{
                "nomeEvento": "Etapa com programação parcial",
                "inicio": "15/02/2027",
                "fim": "15/02/2027",
                "sessoes": [
                    {"nome": "Practice", "data": "15/02/2027", "horario": "12:00"},
                    {"nome": "Qualifying", "data": "15/02/2027", "horario": "13:00"},
                ],
            }],
        })

    def test_preserva_sessoes_com_mesmo_horario_sem_fonte_secundaria(self):
        cup = [corrida("Etapa", "Pista", [
            sessao("Practice", 1, "2026-05-30T21:40:00Z"),
            sessao("Qualifying", 2, "2026-05-30T21:40:00Z"),
        ])]
        dados = extrair_temporada(2026, 1, cup)
        sessoes = dados["etapas"][0]["sessoes"]
        self.assertEqual([s["nome"] for s in sessoes], ["Practice", "Qualifying"])
        self.assertEqual([s["horario"] for s in sessoes], ["18:40", "18:40"])

    def test_atualizador_baixa_feed_cup_e_feed_compartilhado(self):
        respostas = {
            "https://cf.nascar.com/cacher/2026/1/race_list_basic.json": self.cup,
            "https://cf.nascar.com/cacher/2026/race_list_basic.json": self.feed_compartilhado,
        }
        chamadas = []

        def baixar(url):
            chamadas.append(url)
            return respostas[url]

        with tempfile.TemporaryDirectory() as pasta:
            resultado = atualizar(2026, Path(pasta), baixar)
            self.assertEqual(
                chamadas,
                [
                    "https://cf.nascar.com/cacher/2026/1/race_list_basic.json",
                    "https://cf.nascar.com/cacher/2026/race_list_basic.json",
                ],
            )
            self.assertFalse(any("feed.nascar.com/api/" in url for url in chamadas))
            self.assertEqual(len(resultado), 3)
            for arquivo in (
                "nascar_cup_calendar.json",
                "nascar_xfinity_calendar.json",
                "nascar_truck_calendar.json",
            ):
                self.assertTrue((Path(pasta) / arquivo).is_file())


    def test_falha_na_agenda_preserva_sessoes_sem_horario_e_nao_quebra_ordenacao(self):
        dados = {
            "etapas": [{
                "nomeEvento": "Etapa teste",
                "circuito": "Pista teste",
                "inicio": "30/05/2026",
                "fim": "31/05/2026",
                "sessoes": [
                    {"nome": "Corrida", "data": "31/05/2026", "horario": "20:00"},
                ],
            }]
        }
        existente = {
            "etapas": [{
                "nomeEvento": "Etapa teste",
                "circuito": "Pista teste",
                "sessoes": [
                    {"nome": "Garage Hours", "data": "31/05/2026", "horario": "A confirmar"},
                    {"nome": "Driver Meeting", "data": "31/05/2026", "horario": ""},
                    {"nome": "Practice", "data": "30/05/2026", "horario": "17:30"},
                ],
            }]
        }

        preservar_sessoes_publicadas_sem_agenda(
            dados, existente, {"Etapa teste"}
        )

        sessoes = dados["etapas"][0]["sessoes"]
        self.assertEqual(
            [item["nome"] for item in sessoes],
            ["Practice", "Corrida"],
        )
        self.assertNotIn("Garage Hours", [item["nome"] for item in sessoes])
        self.assertNotIn("Driver Meeting", [item["nome"] for item in sessoes])




    def test_descarta_sessoes_provisorias_que_ja_estao_no_cache_da_mesma_temporada(self):
        respostas = {
            "https://cf.nascar.com/cacher/2027/1/race_list_basic.json": [
                corrida("Daytona 500", "Daytona International Speedway", [],
                        date_scheduled="2027-02-21T00:00:00")
            ],
            "https://cf.nascar.com/cacher/2027/race_list_basic.json": {
                "series_2": [corrida("United Rentals 300", "Daytona International Speedway", [],
                                     date_scheduled="2027-02-20T00:00:00")],
                "series_3": [corrida("Fresh From Florida 250", "Daytona International Speedway", [],
                                     date_scheduled="2027-02-19T00:00:00")],
            },
        }
        sessao_provisoria = {
            "nome": "Corrida", "data": "15/02/2027",
            "horario": "15:30", "provisorio": True,
        }
        arquivos = {
            "nascar_cup_calendar.json": ("NASCAR Cup Series", "Daytona 500"),
            "nascar_xfinity_calendar.json": ("NASCAR O'Reilly Auto Parts Series", "United Rentals 300"),
            "nascar_truck_calendar.json": ("NASCAR Craftsman Truck Series", "Fresh From Florida 250"),
        }
        with tempfile.TemporaryDirectory() as pasta:
            diretorio = Path(pasta)
            for arquivo, (categoria, evento) in arquivos.items():
                (diretorio / arquivo).write_text(__import__("json").dumps({
                    "temporada": 2027, "categoria": categoria,
                    "etapas": [{
                        "etapa": 1, "nomeEvento": evento,
                        "circuito": "Daytona International Speedway",
                        "pais": "Estados Unidos", "inicio": "21/02/2027",
                        "fim": "21/02/2027", "sessoes": [sessao_provisoria],
                    }],
                }), encoding="utf-8")

            originais = {
                arquivo: (diretorio / arquivo).read_text(encoding="utf-8")
                for arquivo in arquivos
            }

            with self.assertRaisesRegex(ValueError, "ainda não possui sessões confirmadas"):
                atualizar(2027, diretorio, lambda url: respostas[url])

            for arquivo, original in originais.items():
                self.assertEqual(
                    (diretorio / arquivo).read_text(encoding="utf-8"),
                    original,
                )

    def test_nao_apaga_temporada_anterior_quando_nova_ainda_nao_tem_sessoes(self):
        respostas = {
            "https://cf.nascar.com/cacher/2027/1/race_list_basic.json": [
                corrida("Daytona 500", "Daytona International Speedway", [],
                        date_scheduled="2027-02-21T00:00:00")
            ],
            "https://cf.nascar.com/cacher/2027/race_list_basic.json": {
                "series_2": [corrida("United Rentals 300", "Daytona International Speedway", [],
                                     date_scheduled="2027-02-20T00:00:00")],
                "series_3": [corrida("Fresh From Florida 250", "Daytona International Speedway", [],
                                     date_scheduled="2027-02-19T00:00:00")],
            },
        }
        sessao_antiga = {
            "nome": "Corrida", "data": "15/02/2026",
            "horario": "15:30", "provisorio": True,
        }
        arquivos = {
            "nascar_cup_calendar.json": ("NASCAR Cup Series", "Daytona 500"),
            "nascar_xfinity_calendar.json": ("NASCAR O'Reilly Auto Parts Series", "United Rentals 300"),
            "nascar_truck_calendar.json": ("NASCAR Craftsman Truck Series", "Fresh From Florida 250"),
        }
        with tempfile.TemporaryDirectory() as pasta:
            diretorio = Path(pasta)
            for arquivo, (categoria, evento) in arquivos.items():
                (diretorio / arquivo).write_text(__import__("json").dumps({
                    "temporada": 2026, "categoria": categoria,
                    "etapas": [{
                        "etapa": 1, "nomeEvento": evento,
                        "circuito": "Daytona International Speedway",
                        "pais": "Estados Unidos", "inicio": "11/02/2026",
                        "fim": "15/02/2026", "sessoes": [sessao_antiga],
                    }],
                }), encoding="utf-8")

            originais = {
                arquivo: (diretorio / arquivo).read_text(encoding="utf-8")
                for arquivo in arquivos
            }

            with self.assertRaisesRegex(ValueError, "ainda não possui sessões confirmadas"):
                atualizar(2027, diretorio, lambda url: respostas[url])

            for arquivo, original in originais.items():
                self.assertEqual(
                    (diretorio / arquivo).read_text(encoding="utf-8"),
                    original,
                )

if __name__ == "__main__":
    unittest.main()


class DescobertaTemporadaNascarTest(unittest.TestCase):
    def test_tenta_proxima_temporada_somente_apos_o_fim_da_atual(self):
        ano = datetime.now(timezone.utc).year
        cache = {
            "temporada": ano,
            "etapas": [{
                "inicio": "01/01/2026",
                "fim": (date.today() - timedelta(days=2)).strftime("%d/%m/%Y"),
            }],
        }
        with patch.object(nascar, "ler_existente", return_value=cache), patch.object(
            nascar, "atualizar", return_value={}
        ) as atualizar_mock:
            nascar.main()
        atualizar_mock.assert_called_once_with(ano + 1)

    def test_volta_para_temporada_atual_se_feed_futuro_nao_estiver_pronto(self):
        ano = datetime.now(timezone.utc).year
        cache = {
            "temporada": ano,
            "etapas": [{
                "inicio": "01/01/2026",
                "fim": (date.today() - timedelta(days=2)).strftime("%d/%m/%Y"),
            }],
        }
        with patch.object(nascar, "ler_existente", return_value=cache), patch.object(
            nascar, "atualizar", side_effect=[ValueError("feed futuro incompleto"), {}]
        ) as atualizar_mock:
            nascar.main()
        self.assertEqual(
            [chamada.args[0] for chamada in atualizar_mock.call_args_list],
            [ano + 1, ano],
        )

    def test_preserva_temporada_futura_quando_feed_futuro_esta_incompleto(self):
        ano = datetime.now(timezone.utc).year
        cache = {"temporada": ano + 1, "etapas": []}
        with patch.object(nascar, "ler_existente", return_value=cache), patch.object(
            nascar, "atualizar", side_effect=ValueError("feed futuro incompleto")
        ) as atualizar_mock:
            nascar.main()
        atualizar_mock.assert_called_once_with(ano + 1)
