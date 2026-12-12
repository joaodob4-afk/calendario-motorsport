import sys
import tempfile
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))

from atualizar_nascar import (
    extrair_temporada, converter_instante, selecionar_corridas, atualizar,
    preservar_sessoes_publicadas_sem_agenda
)


def corrida(nome, pista, sessoes, race_id=1):
    return {"race_id": race_id, "race_name": nome, "track_name": pista, "schedule": sessoes}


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
                ],
            }],
        }

        filtrado = atualizar_nascar.filtrar_sessoes_de_pista(existente)

        self.assertEqual(
            [s["nome"] for s in filtrado["etapas"][0]["sessoes"]],
            ["Practice 1", "Qualifying", "Corrida"],
        )
        # O calendário original não é mutado; só a cópia usada na preservação muda.
        self.assertEqual(len(existente["etapas"][0]["sessoes"]), 5)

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

    def test_corrida_sem_agenda_nao_e_descartada_silenciosamente(self):
        sem_agenda = [corrida("Etapa sem agenda", "Pista teste", [])]
        with self.assertRaisesRegex(ValueError, "Etapa sem agenda"):
            extrair_temporada(2026, 1, sem_agenda)

    def test_agenda_detalhada_recupera_corrida_quando_feed_basico_vem_vazio(self):
        cup = [corrida("Etapa recuperada", "Pista teste", [], race_id=987)]
        agenda = [sessao("Race", 3, "2026-08-01T18:00:00Z")]
        respostas = {
            "https://cf.nascar.com/cacher/2026/1/race_list_basic.json": cup,
            "https://cf.nascar.com/cacher/2026/race_list_basic.json": self.feed_compartilhado,
            "https://feed.nascar.com/api/weekendschedule/987?v=1": agenda,
        }
        chamadas = []

        def baixar(url):
            chamadas.append(url)
            return respostas[url]

        with tempfile.TemporaryDirectory() as pasta:
            atualizar(2026, Path(pasta), baixar)
            salvo = __import__("json").loads(
                (Path(pasta) / "nascar_cup_calendar.json").read_text(encoding="utf-8")
            )

        self.assertIn("https://feed.nascar.com/api/weekendschedule/987?v=1", chamadas)
        self.assertEqual(salvo["etapas"][0]["nomeEvento"], "Etapa recuperada")
        self.assertEqual([s["nome"] for s in salvo["etapas"][0]["sessoes"]], ["Corrida"])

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

    def test_detecta_sessoes_sem_horario_para_consultar_agenda_detalhada(self):
        import atualizar_nascar
        agenda = [
            sessao("Practice", 1, "2026-05-30T21:40:00Z"),
            {"event_name": "Qualifying", "run_type": 2},
        ]
        self.assertTrue(atualizar_nascar.agenda_tem_sessoes_sem_horario(agenda))
        self.assertFalse(
            atualizar_nascar.agenda_tem_sessoes_sem_horario(
                [sessao("Practice", 1, "2026-05-30T21:40:00Z")]
            )
        )

    def test_falha_na_agenda_com_sessao_sem_horario_preserva_calendario_existente(self):
        cup = [corrida("Etapa sem horário", "Pista de teste", [
            sessao("Practice", 1, "2026-05-30T21:40:00Z"),
            {"event_name": "Qualifying", "run_type": 2},
        ], race_id=987)]
        respostas = {
            "https://cf.nascar.com/cacher/2026/1/race_list_basic.json": cup,
            "https://cf.nascar.com/cacher/2026/race_list_basic.json": self.feed_compartilhado,
        }
        existente = {
            "temporada": 2026,
            "etapas": [{
                "nomeEvento": "Etapa sem horário",
                "circuito": "Pista de teste",
                "inicio": "30/05/2026",
                "fim": "30/05/2026",
                "sessoes": [
                    {"nome": "Practice", "data": "30/05/2026", "horario": "18:40"},
                    {"nome": "Qualifying", "data": "30/05/2026", "horario": "19:40"},
                    {"nome": "Corrida", "data": "31/05/2026", "horario": "20:00"},
                ],
            }],
        }
        chamadas = []

        def baixar(url):
            chamadas.append(url)
            if url.endswith("/987?v=1"):
                raise ValueError("agenda detalhada indisponível")
            return respostas[url]

        with tempfile.TemporaryDirectory() as pasta:
            caminho = Path(pasta) / "nascar_cup_calendar.json"
            caminho.write_text(__import__("json").dumps(existente), encoding="utf-8")
            atualizar(2026, Path(pasta), baixar)
            salvo = __import__("json").loads(caminho.read_text(encoding="utf-8"))

        self.assertIn("https://feed.nascar.com/api/weekendschedule/987?v=1", chamadas)
        sessoes = salvo["etapas"][0]["sessoes"]
        self.assertEqual(
            [(s["nome"], s["horario"]) for s in sessoes],
            [("Practice", "18:40"), ("Qualifying", "19:40"), ("Corrida", "20:00")],
        )

    def test_atualizacao_recusa_etapa_nova_sem_corrida_sem_gravar_assets(self):
        cup = [corrida("Etapa incompleta", "Pista de teste", [
            sessao("Practice", 1, "2026-05-30T21:40:00Z"),
            sessao("Qualifying", 2, "2026-05-30T22:40:00Z"),
        ])]
        respostas = {
            "https://cf.nascar.com/cacher/2026/1/race_list_basic.json": cup,
            "https://cf.nascar.com/cacher/2026/race_list_basic.json": self.feed_compartilhado,
        }

        with tempfile.TemporaryDirectory() as pasta:
            with self.assertRaisesRegex(ValueError, "sem sessão de corrida"):
                atualizar(2026, Path(pasta), lambda url: respostas[url])
            self.assertFalse((Path(pasta) / "nascar_cup_calendar.json").exists())
            self.assertFalse((Path(pasta) / "nascar_xfinity_calendar.json").exists())
            self.assertFalse((Path(pasta) / "nascar_truck_calendar.json").exists())

    def test_validacao_aceita_corrida_e_recusa_programacao_parcial(self):
        import atualizar_nascar
        atualizar_nascar.validar_sessoes_de_corrida({
            "categoria": "NASCAR Cup Series",
            "etapas": [{
                "nomeEvento": "Daytona 500",
                "sessoes": [{"nome": "Corrida", "data": "15/02/2026", "horario": "15:30"}],
            }],
        })
        with self.assertRaisesRegex(ValueError, "sem sessão de corrida"):
            atualizar_nascar.validar_sessoes_de_corrida({
                "categoria": "NASCAR Cup Series",
                "etapas": [{
                    "nomeEvento": "Etapa incompleta",
                    "sessoes": [{"nome": "Practice", "data": "15/02/2026", "horario": "12:00"}],
                }],
            })

    def test_validacao_aceita_duels_como_corridas_classificatorias(self):
        import atualizar_nascar
        atualizar_nascar.validar_sessoes_de_corrida({
            "categoria": "NASCAR Cup Series",
            "etapas": [{
                "nomeEvento": "America 250 Florida Duel at DAYTONA",
                "sessoes": [
                    {"nome": "Qualifying Race 1", "data": "12/02/2026", "horario": "21:00"},
                    {"nome": "Qualifying Race 2", "data": "12/02/2026", "horario": "22:45"},
                ],
            }],
        })

    def test_classificacao_comum_nao_substitui_uma_corrida(self):
        import atualizar_nascar
        with self.assertRaisesRegex(ValueError, "sem sessão de corrida"):
            atualizar_nascar.validar_sessoes_de_corrida({
                "categoria": "NASCAR Cup Series",
                "etapas": [{
                    "nomeEvento": "Etapa incompleta",
                    "sessoes": [
                        {"nome": "Practice", "data": "15/02/2026", "horario": "12:00"},
                        {"nome": "Qualifying", "data": "15/02/2026", "horario": "13:00"},
                    ],
                }],
            })

    def test_agenda_detalhada_corrige_horarios_repetidos_do_feed_resumido(self):
        cup = [corrida("Cracker Barrel 400", "Nashville Superspeedway", [
            sessao("Practice", 1, "2026-05-30T21:40:00Z"),
            sessao("Qualifying (Impound)", 2, "2026-05-30T21:40:00Z"),
            sessao("Race", 3, "2026-05-31T23:00:00Z"),
        ], race_id=987)]
        agenda_oficial = [
            sessao("Practice", 1, "2026-05-30T20:30:00Z"),
            sessao("Qualifying (Impound)", 2, "2026-05-30T21:40:00Z"),
            sessao("Race", 3, "2026-05-31T23:00:00Z"),
        ]
        self.assertTrue(__import__("atualizar_nascar").agenda_tem_horarios_duplicados(cup[0]["schedule"]))
        self.assertFalse(__import__("atualizar_nascar").agenda_tem_horarios_duplicados(agenda_oficial))
        dados = extrair_temporada(2026, 1, cup, {987: agenda_oficial})
        sessoes = dados["etapas"][0]["sessoes"]
        self.assertEqual([s["horario"] for s in sessoes], ["17:30", "18:40", "20:00"])

    def test_preserva_sessoes_com_mesmo_horario_sem_fonte_secundaria(self):
        cup = [corrida("Etapa", "Pista", [
            sessao("Practice", 1, "2026-05-30T21:40:00Z"),
            sessao("Qualifying", 2, "2026-05-30T21:40:00Z"),
        ])]
        dados = extrair_temporada(2026, 1, cup)
        sessoes = dados["etapas"][0]["sessoes"]
        self.assertEqual([s["nome"] for s in sessoes], ["Practice", "Qualifying"])
        self.assertEqual([s["horario"] for s in sessoes], ["18:40", "18:40"])

    def test_mescla_agendas_sem_perder_sessao_ausente_na_fonte_detalhada(self):
        import atualizar_nascar
        basica = [
            sessao("Practice", 1, "2026-07-04T17:30:00Z"),
            {**sessao("Qualifying", 2, "2026-07-04T18:00:00Z"), "notes": "Canceled"},
        ]
        detalhada = [
            sessao("Practice", 1, "2026-07-04T17:00:00Z"),
        ]
        mesclada = atualizar_nascar.mesclar_agendas(basica, detalhada)
        self.assertEqual([s["event_name"] for s in mesclada], ["Practice", "Qualifying"])
        self.assertEqual(mesclada[0]["start_time_utc"], "2026-07-04T17:00:00Z")
        self.assertEqual(mesclada[1]["notes"], "Canceled")

    def test_agenda_secundaria_preserva_sessoes_canceladas_e_postergadas(self):
        import atualizar_nascar
        corrida_teste = {"race_id": 99, "race_name": "Teste"}
        respostas = [
            sessao("Practice", 1, "2026-07-04T17:30:00Z"),
            {**sessao("Qualifying", 2, "2026-07-04T17:30:00Z"), "notes": "Canceled"},
            {**sessao("Practice", 1, "2026-07-03T20:30:00Z"), "notes": "Postponed"},
        ]
        agenda = atualizar_nascar.obter_agenda_corrida(
            corrida_teste, lambda url: respostas
        )
        self.assertEqual(
            [s["event_name"] for s in agenda],
            ["Practice", "Qualifying", "Practice"],
        )

    def test_atualizador_consulta_agenda_oficial_quando_feed_repete_horario(self):
        cup = [corrida("Cracker Barrel 400", "Nashville Superspeedway", [
            sessao("Practice", 1, "2026-05-30T21:40:00Z"),
            sessao("Qualifying (Impound)", 2, "2026-05-30T21:40:00Z"),
            sessao("Race", 3, "2026-05-31T23:00:00Z"),
        ], race_id=987)]
        agenda = [
            sessao("Practice", 1, "2026-05-30T20:30:00Z"),
            sessao("Qualifying (Impound)", 2, "2026-05-30T21:40:00Z"),
            sessao("Race", 3, "2026-05-31T23:00:00Z"),
        ]
        respostas = {
            "https://cf.nascar.com/cacher/2026/1/race_list_basic.json": cup,
            "https://cf.nascar.com/cacher/2026/race_list_basic.json": self.feed_compartilhado,
            "https://feed.nascar.com/api/weekendschedule/987?v=1": agenda,
        }
        chamadas = []

        def baixar(url):
            chamadas.append(url)
            return respostas[url]

        with tempfile.TemporaryDirectory() as pasta:
            atualizar(2026, Path(pasta), baixar)
            salvo = __import__("json").loads(
                (Path(pasta) / "nascar_cup_calendar.json").read_text(encoding="utf-8")
            )

        self.assertIn("https://feed.nascar.com/api/weekendschedule/987?v=1", chamadas)
        self.assertEqual(
            [s["horario"] for s in salvo["etapas"][0]["sessoes"]],
            ["17:30", "18:40", "20:00"],
        )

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
            self.assertEqual(chamadas, list(respostas))
            self.assertEqual(len(resultado), 3)
            for arquivo in (
                "nascar_cup_calendar.json",
                "nascar_xfinity_calendar.json",
                "nascar_truck_calendar.json",
            ):
                self.assertTrue((Path(pasta) / arquivo).is_file())


    def test_falha_na_agenda_preserva_somente_horarios_ausentes_ou_duplicados(self):
        import atualizar_nascar

        dados = {
            "etapas": [{
                "nomeEvento": "Etapa teste",
                "circuito": "Pista teste",
                "inicio": "30/05/2026",
                "fim": "31/05/2026",
                "sessoes": [
                    {"nome": "Practice", "data": "30/05/2026", "horario": "17:30"},
                    {"nome": "Qualifying", "data": "30/05/2026", "horario": "17:30"},
                    {"nome": "Corrida", "data": "31/05/2026", "horario": "20:00"},
                ],
            }]
        }
        existente = {
            "etapas": [{
                "nomeEvento": "Etapa teste",
                "circuito": "Pista teste",
                "sessoes": [
                    {"nome": "Practice", "data": "30/05/2026", "horario": "16:30"},
                    {"nome": "Qualifying", "data": "30/05/2026", "horario": "18:30"},
                    {"nome": "Corrida", "data": "31/05/2026", "horario": "19:00"},
                ],
            }]
        }

        preservadas = atualizar_nascar.preservar_sessoes_publicadas_sem_agenda(
            dados, existente, {"Etapa teste"}
        )

        sessoes = dados["etapas"][0]["sessoes"]
        self.assertEqual(preservadas, 2)
        self.assertEqual(
            [(s["nome"], s["horario"]) for s in sessoes],
            [("Practice", "16:30"), ("Qualifying", "18:30"), ("Corrida", "20:00")],
        )

    def test_horario_atual_confirmado_nao_e_substituido_por_cache_antigo(self):
        import atualizar_nascar

        dados = {
            "etapas": [{
                "nomeEvento": "Etapa teste",
                "circuito": "Pista teste",
                "inicio": "30/05/2026",
                "fim": "31/05/2026",
                "sessoes": [
                    {"nome": "Practice", "data": "30/05/2026", "horario": "17:30"},
                    {"nome": "Qualifying", "data": "30/05/2026", "horario": "18:40"},
                    {"nome": "Corrida", "data": "31/05/2026", "horario": "20:00"},
                ],
            }]
        }
        existente = {
            "etapas": [{
                "nomeEvento": "Etapa teste",
                "circuito": "Pista teste",
                "sessoes": [
                    {"nome": "Practice", "data": "30/05/2026", "horario": "16:30"},
                    {"nome": "Qualifying", "data": "30/05/2026", "horario": "18:00"},
                    {"nome": "Corrida", "data": "31/05/2026", "horario": "19:00"},
                ],
            }]
        }

        atualizar_nascar.preservar_sessoes_publicadas_sem_agenda(
            dados, existente, {"Etapa teste"}
        )

        self.assertEqual(
            [s["horario"] for s in dados["etapas"][0]["sessoes"]],
            ["17:30", "18:40", "20:00"],
        )

    def test_falha_na_agenda_detalhada_preserva_horarios_e_sessoes_publicados(self):
        dados = {
            "etapas": [{
                "nomeEvento": "Cracker Barrel 400",
                "circuito": "Nashville Superspeedway",
                "inicio": "30/05/2026",
                "fim": "31/05/2026",
                "sessoes": [
                    {"nome": "Practice", "data": "30/05/2026", "horario": "18:40"},
                    {"nome": "Qualifying (Impound)", "data": "30/05/2026", "horario": "18:40"},
                    {"nome": "Corrida", "data": "31/05/2026", "horario": "20:00"},
                ],
            }]
        }
        existente = {
            "etapas": [{
                "nomeEvento": "Cracker Barrel 400",
                "circuito": "Nashville Superspeedway",
                "sessoes": [
                    {"nome": "Practice", "data": "30/05/2026", "horario": "17:30"},
                    {"nome": "Qualifying (Impound)", "data": "30/05/2026", "horario": "18:40"},
                    {"nome": "Corrida", "data": "31/05/2026", "horario": "20:00"},
                    {"nome": "Garage Hours", "data": "31/05/2026", "horario": "17:00"},
                ],
            }]
        }

        preservadas = preservar_sessoes_publicadas_sem_agenda(
            dados, existente, {"Cracker Barrel 400"}
        )

        sessoes = dados["etapas"][0]["sessoes"]
        self.assertEqual(preservadas, 2)
        self.assertEqual(
            [(s["nome"], s["horario"]) for s in sessoes if s["nome"] == "Practice"],
            [("Practice", "17:30")],
        )
        self.assertNotIn(
            "Garage Hours",
            [s["nome"] for s in sessoes],
        )
        self.assertEqual(len(sessoes), 3)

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


if __name__ == "__main__":
    unittest.main()
