"""Testes offline do atualizador do WEC e do JSON embutido no app."""
import importlib.util
import json
import re
import tempfile
import unittest
from datetime import date, datetime, timedelta
from pathlib import Path
from unittest.mock import patch

RAIZ = Path(__file__).resolve().parents[3]
SPEC = importlib.util.spec_from_file_location(
    "atualizar_wec", RAIZ / ".github" / "scripts" / "atualizar_wec.py"
)
wec = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(wec)

ASSET = RAIZ / "app" / "src" / "main" / "assets" / "wec_calendar.json"


def pagina(titulo, periodo, nome_evento, sessoes, menu="", location=None):
    ld = {
        "@context": "https://schema.org",
        "@type": "SportsEvent",
        "name": nome_evento,
        "location": location or {"name": "Barcelona", "address": "Barcelona, ESP"},
        "subEvent": [
            {"@type": "SportsEvent", "name": nome, "startDate": inicio}
            for nome, inicio in sessoes
        ],
    }
    return (
        "<html><head><script type=\"application/ld+json\">"
        + json.dumps(ld)
        + "</script></head><body>"
        + f"<nav>{menu}</nav><h1>{titulo}</h1><p>{periodo}</p></body></html>"
    )


SESSOES_BARCELONA = [
    ("Free Practice 1 - 6 Hours of Barcelona", "2026-10-16T11:30:00+02:00"),
    ("Free Practice 3 - LMGT3 - 6 Hours of Barcelona", "2026-10-17T08:50:00+02:00"),
    ("Qualifying - HYPERCAR - 6 Hours of Barcelona", "2026-10-17T15:40:00+02:00"),
    ("Hyperpole - HYPERCAR - 6 Hours of Barcelona", "2026-10-17T16:00:00+02:00"),
    ("Race - 6 Hours of Barcelona", "2026-10-18T12:00:00+02:00"),
]

HTML_BARCELONA = pagina(
    "6 Hours of Barcelona presented by Visit Qatar",
    "From 16 to 18 October 2026",
    "WEC 6 Hours of Barcelona 2026",
    SESSOES_BARCELONA,
    menu="From 1 to 3 January 2020",  # texto de menu/carrossel que deve ser ignorado
).replace(
    "</body>",
    "<p>Free Practice 1 11:30</p><p>Free Practice 3 - LMGT3 08:50</p>"
    "<p>Qualifying - HYPERCAR 15:40</p><p>Hyperpole - HYPERCAR 16:00</p>"
    "<p>Race 12:00</p></body>",
)


class AtualizadorWecTest(unittest.TestCase):
    def test_descobre_etapas_e_ignora_prologue_e_outros_links(self):
        html = """
            <a href="https://www.fiawec.com/en/race/official-prologue-imola-2026">P</a>
            <a href="https://www.fiawec.com/en/race/6-hours-of-imola-2026">I</a>
            <a href="/en/race/6-hours-of-imola-2026">repetido</a>
            <a href="https://www.fiawec.com/en/race/qatar-1812km-2027">Q</a>
            <a href="https://www.fiawec.com/en/race/summary/4948">resumo</a>
            <a href="https://www.fiawec.com/en/race/calendar/5065">calendário</a>
        """
        self.assertEqual(
            wec.descobrir_corridas(html), ["6-hours-of-imola-2026", "qatar-1812km-2027"]
        )

    def test_traduz_nomes_das_sessoes(self):
        curto = "6 Hours of Barcelona"
        casos = {
            "Free Practice 1 - 6 Hours of Barcelona": "Treino Livre 1",
            "Free Practice 3 - LMGT3 - 6 Hours of Barcelona": "Treino Livre 3 LMGT3",
            "Qualifying - HYPERCAR - 6 Hours of Barcelona": "Classificação Hypercar",
            "Hyperpole - LMGT3 - 6 Hours of Barcelona": "Hyperpole LMGT3",
            "Race - 6 Hours of Barcelona": "Corrida",
            "Hyperpole 1 - HYPERCAR - 6 Hours of Barcelona": "Hyperpole 1 Hypercar",
        }
        for original, esperado in casos.items():
            with self.subTest(original=original):
                self.assertEqual(wec.traduzir_sessao(original, curto), esperado)

    def test_remove_nome_da_etapa_mesmo_escrito_diferente(self):
        self.assertEqual(
            wec.traduzir_sessao("Free Practice 2 - TotalEnergies 6 Hours of Spa-Francorchamps", ""),
            "Treino Livre 2",
        )

    def test_nome_curto_do_evento(self):
        self.assertEqual(
            wec.nome_curto_do_evento("WEC 6 Hours of Barcelona 2026"), "6 Hours of Barcelona"
        )

    def test_le_etapa_convertendo_para_brasilia(self):
        etapa = wec.ler_etapa("6-hours-of-barcelona-2026", HTML_BARCELONA)
        sessoes = {s["nome"]: s for s in etapa["sessoes"]}

        # 11:30 em Barcelona (UTC+2) são 06:30 em Brasília (UTC-3).
        self.assertEqual(sessoes["Treino Livre 1"]["data"], "16/10/2026")
        self.assertEqual(sessoes["Treino Livre 1"]["horario"], "06:30")
        self.assertEqual(sessoes["Corrida"]["data"], "18/10/2026")
        self.assertEqual(sessoes["Corrida"]["horario"], "07:00")
        self.assertEqual(
            [s["nome"] for s in etapa["sessoes"]],
            [
                "Treino Livre 1",
                "Treino Livre 3 LMGT3",
                "Classificação Hypercar",
                "Hyperpole Hypercar",
                "Corrida",
            ],
        )

    def test_nao_confia_no_horario_jsonld_quando_site_mostra_tbc(self):
        html = pagina(
            "24 Hours of Le Mans",
            "From 6 to 13 June 2027",
            "WEC 24 Hours of Le Mans 2027",
            [
                ("Free Practice 1 - 24 Hours of Le Mans", "2027-06-06T07:00:00+02:00"),
                ("Race - 24 Hours of Le Mans", "2027-06-12T07:00:00+02:00"),
            ],
        ).replace("</body>", "<p>June 6th Free Practice 1 TBC</p><p>June 12th Race 04:00 PM</p></body>")

        etapa = wec.ler_etapa("24-hours-of-le-mans-2027", html)
        sessoes = {s["nome"]: s for s in etapa["sessoes"]}

        self.assertEqual(sessoes["Treino Livre 1"]["horario"], "A confirmar")
        self.assertEqual(sessoes["Treino Livre 1"]["data"], "06/06/2027")
        self.assertEqual(sessoes["Corrida"]["horario"], "11:00")
        self.assertEqual(sessoes["Corrida"]["data"], "12/06/2027")

    def test_nao_confia_no_horario_jsonld_sem_horario_visivel(self):
        html = pagina(
            "Rolex 6 Hours of Sao Paulo",
            "From 9 to 11 July 2027",
            "WEC Rolex 6 Hours of Sao Paulo 2027",
            [("Race - Rolex 6 Hours of Sao Paulo", "2027-07-11T11:30:00-03:00")],
        )

        etapa = wec.ler_etapa("rolex-6-hours-of-sao-paulo-2027", html)

        self.assertEqual(etapa["sessoes"][0]["nome"], "Corrida")
        self.assertEqual(etapa["sessoes"][0]["data"], "11/07/2027")
        self.assertEqual(etapa["sessoes"][0]["horario"], "A confirmar")

    def test_tbc_de_outra_sessao_nao_invalida_horario_jsonld(self):
        html = pagina(
            "24 Hours of Le Mans",
            "From 6 to 13 June 2027",
            "WEC 24 Hours of Le Mans 2027",
            [
                ("Free Practice 1 - 24 Hours of Le Mans", "2027-06-06T07:00:00+02:00"),
                ("Warm-up - 24 Hours of Le Mans", "2027-06-12T09:00:00+02:00"),
            ],
        ).replace(
            "</body>",
            "<p>June 6th Free Practice 1 07:00</p><p>June 12th Warm-up TBC</p></body>",
        )

        etapa = wec.ler_etapa("24-hours-of-le-mans-2027", html)
        sessoes = {s["nome"]: s for s in etapa["sessoes"]}

        self.assertEqual(sessoes["Treino Livre 1"]["horario"], "02:00")
        self.assertEqual(sessoes["Warm-up"]["horario"], "A confirmar")

    def test_preserva_ordem_oficial_quando_warmup_nao_tem_horario(self):
        html = pagina(
            "24 Hours of Le Mans",
            "From 6 to 13 June 2027",
            "WEC 24 Hours of Le Mans 2027",
            [
                ("Warm-up - 24 Hours of Le Mans", "2027-06-12T09:00:00+02:00"),
                ("Race - 24 Hours of Le Mans", "2027-06-12T16:00:00+02:00"),
            ],
        ).replace(
            "</body>",
            "<p>June 12th Warm-up TBC</p><p>June 12th Race 04:00 PM</p></body>",
        )
        etapa = wec.ler_etapa("24-hours-of-le-mans-2027", html)
        self.assertEqual(
            [sessao["nome"] for sessao in etapa["sessoes"]],
            ["Warm-up", "Corrida"],
        )
        self.assertEqual(
            [sessao["horario"] for sessao in etapa["sessoes"]],
            ["A confirmar", "11:00"],
        )


    def test_corrida_fica_depois_do_warmup_mesmo_se_fonte_lista_primeiro(self):
        html = pagina(
            "24 Hours of Le Mans",
            "From 6 to 13 June 2027",
            "WEC 24 Hours of Le Mans 2027",
            [
                ("Free Practice 1 - 24 Hours of Le Mans", "2027-06-06T07:00:00+02:00"),
                ("Race - 24 Hours of Le Mans", "2027-06-12T16:00:00+02:00"),
                ("Warm-up - 24 Hours of Le Mans", "2027-06-12T09:00:00+02:00"),
            ],
        ).replace(
            "</body>",
            "<p>June 12th Race 04:00 PM</p><p>June 12th Warm-up TBC</p></body>",
        )

        etapa = wec.ler_etapa("24-hours-of-le-mans-2027", html)

        self.assertEqual(
            [sessao["nome"] for sessao in etapa["sessoes"]],
            ["Treino Livre 1", "Warm-up", "Corrida"],
        )
        self.assertEqual(etapa["sessoes"][-1]["horario"], "11:00")

    def test_periodo_vem_do_texto_logo_depois_do_titulo(self):
        etapa = wec.ler_etapa("6-hours-of-barcelona-2026", HTML_BARCELONA)

        self.assertEqual((etapa["inicio"], etapa["fim"]), ("16/10/2026", "18/10/2026"))
        self.assertEqual((etapa["circuito"], etapa["pais"]), ("Barcelona", "Espanha"))

    def test_periodo_que_cruza_o_mes(self):
        html = pagina("Teste", "From 29 May to 1 June 2027", "WEC Teste 2027", [])
        etapa = wec.ler_etapa("6-hours-of-monza-2027", html)

        self.assertEqual((etapa["inicio"], etapa["fim"]), ("29/05/2027", "01/06/2027"))

    def test_corrida_de_24_horas_termina_no_dia_seguinte(self):
        html = pagina(
            "24 Hours of Le Mans",
            "From 10 to 14 June 2026",
            "WEC 24 Hours of Le Mans 2026",
            [("Race - 24 Hours of Le Mans", "2026-06-13T16:00:00+02:00")],
        )
        etapa = wec.ler_etapa("24-hours-of-le-mans-2026", html)

        self.assertEqual((etapa["inicio"], etapa["fim"]), ("10/06/2026", "14/06/2026"))
        self.assertEqual(etapa["circuito"], "Circuit de la Sarthe")

    def test_sem_horarios_publicados_a_etapa_fica_sem_sessoes(self):
        html = (
            "<html><body><h1>Qatar 1812km</h1><p>From 25 to 27 March 2027</p></body></html>"
        )
        etapa = wec.ler_etapa("qatar-1812km-2027", html)

        self.assertEqual(etapa["sessoes"], [])
        self.assertEqual((etapa["circuito"], etapa["pais"]), ("Lusail", "Catar"))

    def test_sem_datas_na_pagina_gera_erro(self):
        with self.assertRaises(ValueError):
            wec.ler_etapa("6-hours-of-monza-2026", "<html><body><h1>Monza</h1></body></html>")

    def test_etapa_nova_usa_dados_da_pagina(self):
        html = pagina(
            "6 Hours of Novolandia",
            "From 1 to 3 May 2027",
            "WEC 6 Hours of Novolandia 2027",
            [],
            location={"name": "Novolandia", "address": "Novolandia, ESP"},
        )
        etapa = wec.ler_etapa("6-hours-of-novolandia-2027", html)

        self.assertEqual((etapa["circuito"], etapa["pais"]), ("Novolandia", "Espanha"))

    def test_etapa_nova_aceita_pais_em_postal_address(self):
        evento = {
            "location": {
                "name": "Novolandia",
                "address": {"addressCountry": {"name": "Portugal", "identifier": "PRT"}},
            }
        }
        self.assertEqual(
            wec.local_da_etapa("6-hours-of-novolandia-2027", evento),
            ("Novolandia", "Portugal"),
        )

    def test_etapa_nova_recusa_codigo_de_pais_desconhecido(self):
        evento = {
            "location": {"name": "Novolandia", "address": "Novolandia, XYZ"}
        }
        with self.assertRaisesRegex(ValueError, "código de país não reconhecido"):
            wec.local_da_etapa("6-hours-of-novolandia-2027", evento)

    def test_etapa_nova_recusa_pais_ausente(self):
        evento = {"location": {"name": "Novolandia"}}
        with self.assertRaisesRegex(ValueError, "país ausente"):
            wec.local_da_etapa("6-hours-of-novolandia-2027", evento)

    def test_sessao_sem_fuso_e_ignorada(self):
        html = pagina(
            "Teste",
            "From 1 to 3 May 2027",
            "WEC Teste 2027",
            [("Race - Teste", "2027-05-03T12:00:00")],
        )
        self.assertEqual(wec.ler_etapa("x-2027", html)["sessoes"], [])

    def test_escolhe_a_temporada_com_etapa_por_acontecer(self):
        por_ano = {
            2026: [{"inicio": "06/11/2026", "fim": "08/11/2026"}],
            2027: [{"inicio": "25/03/2027", "fim": "27/03/2027"}],
        }
        self.assertEqual(wec.escolher_temporada(por_ano, date(2026, 10, 17)), 2026)
        self.assertEqual(wec.escolher_temporada(por_ano, date(2026, 11, 9)), 2027)
        self.assertEqual(wec.escolher_temporada(por_ano, date(2028, 1, 1)), 2027)

    def test_etapas_saem_numeradas_em_ordem_de_data(self):
        etapas = [
            {"circuito": "B", "pais": "x", "inicio": "10/07/2026", "fim": "12/07/2026", "sessoes": []},
            {"circuito": "A", "pais": "x", "inicio": "17/04/2026", "fim": "19/04/2026", "sessoes": []},
        ]
        dados = wec.montar(etapas, 2026)

        self.assertEqual([e["etapa"] for e in dados["etapas"]], [1, 2])
        self.assertEqual([e["circuito"] for e in dados["etapas"]], ["A", "B"])
        self.assertEqual(dados["categoria"], "WEC")

    def test_coleta_junta_as_etapas_por_ano(self):
        paginas = {
            wec.PAGINAS_INICIAIS[0]: (
                '<a href="/en/race/6-hours-of-barcelona-2026">a</a>'
                '<a href="/en/race/qatar-1812km-2027">b</a>'
            ),
            wec.BASE + "/en/race/6-hours-of-barcelona-2026": HTML_BARCELONA,
            wec.BASE + "/en/race/qatar-1812km-2027": (
                "<html><body><h1>Qatar</h1><p>From 25 to 27 March 2027</p></body></html>"
            ),
        }
        por_ano = wec.coletar(baixar=lambda url: paginas[url])

        self.assertEqual(sorted(por_ano), [2026, 2027])
        self.assertEqual(por_ano[2026][0]["circuito"], "Barcelona")

    def test_se_uma_pagina_falha_nada_e_atualizado(self):
        def baixar(url):
            if url.endswith("/en/"):
                return '<a href="/en/race/6-hours-of-barcelona-2026">a</a>'
            raise OSError("fora do ar")

        with self.assertRaises(OSError):
            wec.coletar(baixar=baixar)

    def test_erro_se_o_site_nao_listar_etapas(self):
        with self.assertRaises(ValueError):
            wec.coletar(baixar=lambda url: "<html></html>")

    def test_rejeita_calendario_vazio_mas_aceita_reducao_confirmada(self):
        atual = wec.montar(
            [
                {"circuito": "A", "pais": "x", "inicio": "17/04/2026", "fim": "19/04/2026",
                 "sessoes": [{"nome": "Corrida", "data": "19/04/2026", "horario": "08:00"}] * 4},
                {"circuito": "B", "pais": "x", "inicio": "17/06/2026", "fim": "19/06/2026", "sessoes": []},
            ],
            2026,
        )
        vazio = {"temporada": 2026, "categoria": "WEC", "etapas": []}
        reduzido = wec.montar(
            [{"circuito": "A", "pais": "x", "inicio": "17/04/2026", "fim": "19/04/2026", "sessoes": []}],
            2026,
        )

        with self.assertRaises(ValueError):
            wec.validar(vazio)
        wec.validar(reduzido)

        nova_temporada = wec.montar(
            [{"circuito": "A", "pais": "x", "inicio": "17/04/2027", "fim": "19/04/2027", "sessoes": []}],
            2027,
        )
        wec.validar(nova_temporada)

    def test_indice_instavel_e_rejeitado(self):
        indice_a = '<a href="/en/race/6-hours-of-barcelona-2026">a</a>'
        indice_b = '<a href="/en/race/qatar-1812km-2026">b</a>'
        leituras = iter([indice_a, indice_b])

        def baixar(url):
            if url == wec.PAGINAS_INICIAIS[0]:
                return next(leituras)
            return "<html></html>"

        with self.assertRaisesRegex(ValueError, "Nenhuma etapa confirmada"):
            wec.coletar(baixar=baixar)

    def test_pagina_de_etapa_instavel_e_rejeitada(self):
        indice = '<a href="/en/race/6-hours-of-barcelona-2026">a</a>'
        detalhe = iter([
            HTML_BARCELONA,
            HTML_BARCELONA.replace("From 16 to 18 October 2026", "From 17 to 19 October 2026"),
        ])

        def baixar(url):
            if url == wec.PAGINAS_INICIAIS[0]:
                return indice
            if url == wec.BASE + "/en/race/6-hours-of-barcelona-2026":
                return next(detalhe)
            return "<html></html>"

        with self.assertRaisesRegex(ValueError, "WEC: 6-hours-of-barcelona-2026"):
            wec.coletar(baixar=baixar)


    def test_main_nao_deixa_cache_antigo_mascarar_programacao_nova_vazia(self):
        anterior = {
            "temporada": 2026,
            "categoria": "WEC",
            "etapas": [{
                "etapa": 1,
                "circuito": "Imola",
                "pais": "Itália",
                "inicio": "10/04/2026",
                "fim": "12/04/2026",
                "sessoes": [
                    {"nome": "Treino Livre 1", "data": "10/04/2026", "horario": "08:30"}
                ],
            }],
        }
        etapas_novas_sem_programacao = [{
            "circuito": "Imola",
            "pais": "Itália",
            "inicio": "09/04/2027",
            "fim": "11/04/2027",
            "sessoes": [],
        }]

        with tempfile.TemporaryDirectory() as pasta:
            arquivo = Path(pasta) / "wec_calendar.json"
            original = json.dumps(anterior)
            arquivo.write_text(original, encoding="utf-8")
            with patch.object(wec, "ARQUIVO", arquivo), patch.object(
                wec, "coletar", return_value={2027: etapas_novas_sem_programacao}
            ):
                with self.assertRaisesRegex(ValueError, "sem sessões oficiais"):
                    wec.main()

            self.assertEqual(arquivo.read_text(encoding="utf-8"), original)

    def test_main_preserva_sessoes_da_temporada_anterior(self):
        anterior = {
            "temporada": 2026,
            "categoria": "WEC",
            "etapas": [{
                "etapa": 1,
                "circuito": "Imola",
                "pais": "Itália",
                "inicio": "10/04/2026",
                "fim": "12/04/2026",
                "sessoes": [
                    {"nome": "Treino Livre 1", "data": "10/04/2026", "horario": "08:30"}
                ],
            }],
        }
        etapas_atuais = [{
            "circuito": "Imola",
            "pais": "Itália",
            "inicio": "09/04/2027",
            "fim": "11/04/2027",
            "sessoes": [
                {"nome": "Corrida", "data": "11/04/2027", "horario": "11:00"}
            ],
        }]

        with tempfile.TemporaryDirectory() as pasta:
            arquivo = Path(pasta) / "wec_calendar.json"
            arquivo.write_text(json.dumps(anterior), encoding="utf-8")
            with patch.object(wec, "ARQUIVO", arquivo), patch.object(
                wec, "coletar", return_value={2027: etapas_atuais}
            ):
                wec.main()

            salvo = json.loads(arquivo.read_text(encoding="utf-8"))

        sessao = salvo["etapas"][0]["sessoes"][0]
        self.assertEqual(sessao["nome"], "Treino Livre 1")
        self.assertEqual(sessao["horario"], "08:30")
        self.assertEqual(sessao["data"], "09/04/2027")
        self.assertTrue(sessao["provisorio"])


class CalendarioWecEmbutidoTest(unittest.TestCase):
    # O arquivo é atualizado todo dia com os dados do site; os nomes das sessões (e das classes,
    # como "LMP2 & LMGT3" em Le Mans) mudam de etapa para etapa. Por isso o teste só exige um
    # nome limpo, e não uma lista fechada, para nunca quebrar o build por causa de dado novo.

    def setUp(self):
        self.dados = json.loads(ASSET.read_text(encoding="utf-8"))

    def test_estrutura(self):
        self.assertEqual(self.dados["categoria"], "WEC")
        self.assertTrue(str(self.dados["temporada"]).strip())
        self.assertTrue(self.dados["etapas"])

    def test_numeracao_e_datas(self):
        etapas = self.dados["etapas"]
        self.assertEqual([e["etapa"] for e in etapas], list(range(1, len(etapas) + 1)))
        anterior = None
        for e in etapas:
            inicio = datetime.strptime(e["inicio"], "%d/%m/%Y")
            fim = datetime.strptime(e["fim"], "%d/%m/%Y")
            self.assertLessEqual(inicio, fim)
            if anterior:
                self.assertGreaterEqual(inicio, anterior)
            anterior = inicio
            self.assertTrue(e["circuito"].strip())
            self.assertTrue(e["pais"].strip())

    def test_le_mans_mantem_warmup_antes_da_corrida(self):
        etapa = next(e for e in self.dados["etapas"] if e["circuito"] == "Circuit de la Sarthe")
        sessoes = etapa["sessoes"]
        nomes = [sessao["nome"] for sessao in sessoes]
        self.assertLess(nomes.index("Warm-up"), nomes.index("Corrida"))
        self.assertEqual(sessoes[-1]["nome"], "Corrida")

    def test_sessoes_validas_e_perto_do_periodo(self):
        for e in self.dados["etapas"]:
            inicio = datetime.strptime(e["inicio"], "%d/%m/%Y")
            fim = datetime.strptime(e["fim"], "%d/%m/%Y")
            for s in e["sessoes"]:
                with self.subTest(etapa=e["etapa"], sessao=s["nome"]):
                    self.assertTrue(s["nome"].strip())
                    self.assertEqual(s["nome"], s["nome"].strip())
                    self.assertRegex(s["horario"], r"^(?:\d{2}:\d{2}|A confirmar)$")
                    dia = datetime.strptime(s["data"], "%d/%m/%Y")
                    self.assertTrue(inicio - timedelta(days=2) <= dia <= fim + timedelta(days=2))


if __name__ == "__main__":
    unittest.main()


class TemporadaNovaWECTest(unittest.TestCase):
    def test_nao_avanca_para_temporada_nova_sem_sessoes_oficiais(self):
        novo = {"temporada": 2027, "etapas": [{"circuito": "Qatar", "sessoes": []}]}
        existente = {"temporada": 2026, "etapas": [{"circuito": "Le Mans", "sessoes": [{"nome": "Corrida"}]}]}
        with self.assertRaisesRegex(ValueError, "temporada nova ainda incompleta"):
            wec.validar_programacao_temporada_nova(novo, existente)

    def test_mesma_temporada_pode_recuperar_sessoes_do_cache(self):
        novo = {"temporada": 2026, "etapas": [{"circuito": "Le Mans", "sessoes": []}]}
        existente = {"temporada": 2026, "etapas": [{"circuito": "Le Mans", "sessoes": [{"nome": "Corrida"}]}]}
        wec.validar_programacao_temporada_nova(novo, existente)
