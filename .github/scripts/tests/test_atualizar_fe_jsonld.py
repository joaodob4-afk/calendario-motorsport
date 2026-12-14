import importlib.util
import unittest
from pathlib import Path


ROOT = Path(__file__).resolve().parents[1]
SPEC = importlib.util.spec_from_file_location("fe", ROOT / "atualizar_fe.py")
fe = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(fe)


class DescobertaItemListJsonLdTest(unittest.TestCase):
    def test_item_list_em_objeto_raiz(self):
        html = '<script type="application/ld+json">{"itemListElement":[{"item":{"name":"R1 Sao Paulo E-Prix","startDate":"2027-01-01"}}]}</script>'
        self.assertEqual(len(fe.lista_do_calendario(html)["itemListElement"]), 1)

    def test_item_list_em_lista_raiz(self):
        html = '''<script type="application/ld+json">[
          {"@type":"WebSite","name":"Formula E"},
          {"@type":"ItemList","itemListElement":[{"item":{"name":"R1 Sao Paulo E-Prix","startDate":"2027-01-01"}}]}
        ]</script>'''
        self.assertEqual(fe.lista_do_calendario(html)["@type"], "ItemList")

    def test_item_list_dentro_de_graph(self):
        html = '''<script type="application/ld+json">{"@graph":[
          {"@type":"WebSite","name":"Formula E"},
          {"@type":"ItemList","itemListElement":[{"item":{"name":"R1 Sao Paulo E-Prix","startDate":"2027-01-01"}}]}
        ]}</script>'''
        self.assertEqual(fe.lista_do_calendario(html)["@type"], "ItemList")

    def test_ignora_json_ld_invalido_e_procura_proximo_bloco(self):
        html = '''<script type="application/ld+json">{inválido}</script>
        <script type="application/ld+json">{"itemListElement":[{"item":{"name":"R1 Sao Paulo E-Prix","startDate":"2027-01-01"}}]}</script>'''
        self.assertTrue(fe.lista_do_calendario(html)["itemListElement"])

    def test_rejeita_item_list_vazio_e_sem_item_list(self):
        html = '''<script type="application/ld+json">{"@type":"WebSite","name":"site"}</script>
        <script type="application/ld+json">{"@type":"ItemList","itemListElement":[]}</script>'''
        with self.assertRaisesRegex(ValueError, "ItemList"):
            fe.lista_do_calendario(html)

    def test_rejeita_numero_de_rodada_duplicado(self):
        dados = {"itemListElement": [
            {"item": {"name": "R1 Sao Paulo E-Prix", "startDate": "2027-01-01",
                      "location": {"address": {"addressCountry": "BR"}}}},
            {"item": {"name": "R1 Mexico City E-Prix", "startDate": "2027-01-15",
                      "location": {"address": {"addressCountry": "MX"}}}},
        ]}
        with self.assertRaisesRegex(ValueError, "Rodada duplicada"):
            fe.extrair_rodadas(dados)

    def test_rejeita_pais_ausente(self):
        dados = {"itemListElement": [
            {"item": {"name": "R1 Sao Paulo E-Prix", "startDate": "2027-01-01"}}
        ]}
        with self.assertRaisesRegex(ValueError, "País ausente"):
            fe.extrair_rodadas(dados)

    def test_rejeita_data_invalida(self):
        dados = {"itemListElement": [
            {"item": {"name": "R1 Sao Paulo E-Prix", "startDate": "data-invalida",
                      "location": {"address": {"addressCountry": "BR"}}}}
        ]}
        with self.assertRaisesRegex(ValueError, "Data inválida"):
            fe.extrair_rodadas(dados)

    def test_traduz_berlin_para_berlim(self):
        dados = {"itemListElement": [
            {"item": {"name": "R1 Berlin E-Prix", "startDate": "2027-01-01",
                      "location": {"address": {"addressCountry": "DE"}}}}
        ]}
        self.assertEqual(fe.extrair_rodadas(dados)[0]["cidade"], "Berlim")


    def test_indice_oficial_e_aceito_quando_duas_leituras_coincidem(self):
        from unittest.mock import patch
        rodadas = [{"rodada": 1, "cidade": "São Paulo", "pais": "Brasil", "data": fe.date(2027, 1, 1)}]
        with patch.object(fe, "baixar", return_value="<html></html>"), patch.object(
            fe, "lista_do_calendario", return_value={}
        ), patch.object(fe, "extrair_rodadas", side_effect=[rodadas, rodadas]):
            self.assertEqual(fe.obter_rodadas_confirmadas(), rodadas)

    def test_indice_oficial_instavel_e_rejeitado(self):
        from unittest.mock import patch
        parcial = [{"rodada": 1, "cidade": "São Paulo", "pais": "Brasil", "data": fe.date(2027, 1, 1)}]
        completo = parcial + [{"rodada": 2, "cidade": "Cidade do México", "pais": "México", "data": fe.date(2027, 1, 15)}]
        with patch.object(fe, "baixar", return_value="<html></html>"), patch.object(
            fe, "lista_do_calendario", return_value={}
        ), patch.object(fe, "extrair_rodadas", side_effect=[parcial, completo]):
            with self.assertRaisesRegex(ValueError, "mudou entre leituras"):
                fe.obter_rodadas_confirmadas()

    def test_datas_visiveis_do_indice_corrigem_jsonld_desatualizado(self):
        html = """
        <h3>R05 · 03 April 2027</h3>
        <script type="application/ld+json">
        {"itemListElement":[{"item":{
          "name":"R5 Sanya E-Prix",
          "startDate":"2027-04-02",
          "location":{"address":{"addressCountry":"CN"}}
        }}]}
        </script>
        """
        rodada = fe.extrair_rodadas_confirmadas(html)[0]
        self.assertEqual(rodada["rodada"], 5)
        self.assertEqual(rodada["data"], fe.date(2027, 4, 3))

    def test_rotulo_temporada_com_dois_anos(self):
        rodadas = [
            {"data": fe.date(2026, 12, 5)},
            {"data": fe.date(2027, 1, 10)},
        ]
        self.assertEqual(fe.rotulo_temporada(rodadas), "2026/27")

    def test_rotulo_temporada_com_um_ano(self):
        rodadas = [
            {"data": fe.date(2028, 3, 1)},
            {"data": fe.date(2028, 4, 1)},
        ]
        self.assertEqual(fe.rotulo_temporada(rodadas), "2028")

    def test_rotulo_temporada_rejeita_lista_vazia(self):
        with self.assertRaisesRegex(ValueError, "Não há datas"):
            fe.rotulo_temporada([])


class SessoesOficiaisEventoTest(unittest.TestCase):
    HTML_MEXICO = """
    <html><body>
      <h2>Schedule</h2>
      <table>
        <tr><th>Session</th><th>Date</th><th>Track time</th></tr>
        <tr><td>Practice 1</td><td>Fri 15 Jan</td><td>16:15 – 17:00</td></tr>
        <tr><td>Practice 2</td><td>Sat 16 Jan</td><td>07:30 – 08:15</td></tr>
        <tr><td>Qualifying</td><td>Sat 16 Jan</td><td>10:00 – 11:10</td></tr>
        <tr><td>Race</td><td>Sat 16 Jan</td><td>15:05 – 16:00</td></tr>
      </table>
    </body></html>
    """

    def test_extrai_sessoes_e_converte_horario_local_para_brasilia(self):
        sessoes = fe.extrair_sessoes_evento(
            self.HTML_MEXICO, 2027, "America/Mexico_City", 1
        )

        self.assertEqual(
            sessoes,
            [
                {"nome": "Treino Livre 1", "data": "15/01/2027", "horario": "19:15"},
                {"nome": "Treino Livre 2", "data": "16/01/2027", "horario": "10:30"},
                {"nome": "Classificação", "data": "16/01/2027", "horario": "13:00"},
                {"nome": "Corrida (Rodada 1)", "data": "16/01/2027", "horario": "18:05"},
            ],
        )

    def test_reconhece_e_prix_sem_hifen_e_mantem_data_correta_no_mexico(self):
        html = self.HTML_MEXICO.replace("<td>Race</td>", "<td>E Prix</td>")
        sessoes = fe.extrair_sessoes_evento(
            html, 2027, "America/Mexico_City", 1
        )
        corrida = next(s for s in sessoes if s["nome"].startswith("Corrida"))

        self.assertEqual(
            corrida,
            {"nome": "Corrida (Rodada 1)", "data": "16/01/2027", "horario": "18:05"},
        )
        self.assertEqual(
            [s["nome"] for s in sessoes],
            ["Treino Livre 1", "Treino Livre 2", "Classificação", "Corrida (Rodada 1)"],
        )

    def test_preencher_sessoes_etapa_amplia_inicio_quando_fuso_cai_no_dia_anterior(self):
        html = """
        <table>
          <tr><th>Session</th><th>Date</th><th>Track time</th></tr>
          <tr><td>Practice 1</td><td>Fri 15 Jan</td><td>08:00 – 08:45</td></tr>
          <tr><td>Qualifying</td><td>Fri 15 Jan</td><td>09:00 – 10:00</td></tr>
          <tr><td>Race</td><td>Fri 15 Jan</td><td>11:00 – 12:00</td></tr>
        </table>
        """
        etapa = {
            "etapa": 1,
            "circuito": "Tóquio",
            "pais": "Japão",
            "inicio": "15/01/2027",
            "fim": "15/01/2027",
            "sessoes": [
                {"nome": "Corrida (Rodada 1)", "data": "15/01/2027", "horario": "A confirmar"}
            ],
        }

        resultado = fe.preencher_sessoes_etapa(etapa, baixar_html=lambda _: html)

        self.assertTrue(resultado)
        self.assertEqual(etapa["inicio"], "14/01/2027")
        self.assertEqual(etapa["fim"], "15/01/2027")
        self.assertTrue(all(s["data"] == "14/01/2027" for s in etapa["sessoes"]))

    def test_sao_paulo_usa_slug_oficial_com_hifen_e_importa_programacao(self):
        etapa = {
            "etapa": 4,
            "circuito": "São Paulo",
            "pais": "Brasil",
            "inicio": "12/03/2027",
            "fim": "12/03/2027",
            "sessoes": [
                {"nome": "Corrida (Rodada 4)", "data": "12/03/2027", "horario": "A confirmar"}
            ],
        }
        html = """
        <table>
          <tr><th>Session</th><th>Date</th><th>Track time</th></tr>
          <tr><td>Practice 1</td><td>Fri 12 Mar</td><td>16:15 – 17:00</td></tr>
          <tr><td>Practice 2</td><td>Sat 13 Mar</td><td>07:30 – 08:15</td></tr>
          <tr><td>Qualifying</td><td>Sat 13 Mar</td><td>10:00 – 11:10</td></tr>
          <tr><td>E Prix</td><td>Sat 13 Mar</td><td>15:00 – 16:00</td></tr>
        </table>
        """
        urls = []

        def baixar(url):
            urls.append(url)
            return html

        resultado = fe.preencher_sessoes_etapa(etapa, baixar_html=baixar)

        self.assertTrue(resultado)
        self.assertEqual(urls, ["https://www.fiaformulae.com/en/sao-paulo"])
        self.assertEqual(
            etapa["sessoes"],
            [
                {"nome": "Treino Livre 1", "data": "12/03/2027", "horario": "16:15"},
                {"nome": "Treino Livre 2", "data": "13/03/2027", "horario": "07:30"},
                {"nome": "Classificação", "data": "13/03/2027", "horario": "10:00"},
                {"nome": "Corrida (Rodada 4)", "data": "13/03/2027", "horario": "15:00"},
            ],
        )
        self.assertEqual(etapa["fim"], "13/03/2027")

    def test_preenche_sessoes_apenas_para_o_proximo_evento(self):
        etapas = [
            {
                "etapa": 1,
                "circuito": "Cidade do México",
                "pais": "México",
                "inicio": "15/01/2027",
                "fim": "15/01/2027",
                "sessoes": [
                    {"nome": "Corrida (Rodada 1)", "data": "15/01/2027", "horario": "A confirmar"}
                ],
            },
            {
                "etapa": 2,
                "circuito": "Austin",
                "pais": "Estados Unidos",
                "inicio": "06/02/2027",
                "fim": "06/02/2027",
                "sessoes": [
                    {"nome": "Corrida (Rodada 2)", "data": "06/02/2027", "horario": "A confirmar"}
                ],
            },
        ]
        urls = []

        def baixar(url):
            urls.append(url)
            return self.HTML_MEXICO

        resultado = fe.preencher_sessoes_proximo_evento(
            etapas, hoje=fe.date(2026, 11, 12), baixar_html=baixar
        )

        self.assertTrue(resultado)
        self.assertEqual(urls, ["https://www.fiaformulae.com/en/mexicocity"])
        self.assertEqual(len(etapas[0]["sessoes"]), 4)
        self.assertEqual(etapas[0]["fim"], "16/01/2027")
        self.assertEqual(etapas[1]["sessoes"][0]["horario"], "A confirmar")


    def test_atualiza_evento_em_andamento_e_ignora_evento_encerrado(self):
        etapas = [
            {
                "etapa": 1,
                "circuito": "Cidade do México",
                "pais": "México",
                "inicio": "14/01/2027",
                "fim": "14/01/2027",
                "sessoes": [
                    {"nome": "Corrida (Rodada 1)", "data": "14/01/2027", "horario": "A confirmar"}
                ],
            },
            {
                "etapa": 2,
                "circuito": "Cidade do México",
                "pais": "México",
                "inicio": "15/01/2027",
                "fim": "16/01/2027",
                "sessoes": [
                    {"nome": "Corrida (Rodada 2)", "data": "15/01/2027", "horario": "A confirmar"}
                ],
            },
        ]
        urls = []

        def baixar(url):
            urls.append(url)
            return self.HTML_MEXICO

        resultado = fe.preencher_sessoes_eventos(
            etapas, hoje=fe.date(2027, 1, 16), baixar_html=baixar
        )

        self.assertTrue(resultado)
        self.assertEqual(urls, ["https://www.fiaformulae.com/en/mexicocity"])
        self.assertEqual(len(etapas[1]["sessoes"]), 4)
        self.assertEqual(etapas[0]["sessoes"][0]["horario"], "A confirmar")

    def test_etapa_de_rodada_dupla_associa_cada_corrida_a_sua_rodada(self):
        html = """
        <table>
          <tr><th>Session</th><th>Date</th><th>Track time</th></tr>
          <tr><td>Practice 1</td><td>Fri 30 Apr</td><td>09:00 – 09:45</td></tr>
          <tr><td>Qualifying</td><td>Sat 01 May</td><td>10:00 – 11:00</td></tr>
          <tr><td>Race</td><td>Sat 01 May</td><td>15:00 – 16:00</td></tr>
          <tr><td>Practice 2</td><td>Sun 02 May</td><td>09:00 – 09:45</td></tr>
          <tr><td>Qualifying</td><td>Sun 02 May</td><td>10:00 – 11:00</td></tr>
          <tr><td>Race</td><td>Sun 02 May</td><td>15:00 – 16:00</td></tr>
        </table>
        """
        sessoes = fe.extrair_sessoes_evento(
            html, 2027, "Europe/Monaco", [8, 9]
        )
        corridas = [s["nome"] for s in sessoes if s["nome"].startswith("Corrida")]
        self.assertEqual(corridas, ["Corrida (Rodada 8)", "Corrida (Rodada 9)"])

    def test_etapa_de_rodada_dupla_reconhece_eprix_unleashed(self):
        html = """
        <table>
          <tr><th>Session</th><th>Date</th><th>Track time</th></tr>
          <tr><td>Practice 1</td><td>Fri 30 Apr</td><td>09:00 – 09:45</td></tr>
          <tr><td>Qualifying</td><td>Sat 01 May</td><td>10:00 – 11:00</td></tr>
          <tr><td>E-Prix Unleashed</td><td>Sat 01 May</td><td>13:00 – 13:30</td></tr>
          <tr><td>Race</td><td>Sun 02 May</td><td>15:00 – 16:00</td></tr>
        </table>
        """
        sessoes = fe.extrair_sessoes_evento(
            html, 2027, "Europe/Monaco", [8, 9]
        )
        corridas = [s["nome"] for s in sessoes if "Rodada" in s["nome"]]
        self.assertEqual(
            corridas,
            ["E-Prix Unleashed (Rodada 8)", "Corrida (Rodada 9)"],
        )

    def test_etapa_de_rodada_dupla_aceita_programacao_parcial(self):
        html = """
        <table>
          <tr><th>Session</th><th>Date</th><th>Track time</th></tr>
          <tr><td>Practice 1</td><td>Sat 01 May</td><td>09:00 – 09:45</td></tr>
          <tr><td>Race</td><td>Sat 01 May</td><td>15:00 – 16:00</td></tr>
        </table>
        """
        sessoes = fe.extrair_sessoes_evento(
            html, 2027, "Europe/Monaco", [8, 9]
        )
        self.assertEqual(
            sessoes[-1]["nome"],
            "Corrida (Rodada 8)",
        )
        self.assertEqual(len(sessoes), 2)

    def test_programacao_parcial_preserva_corrida_pendente_e_corrige_data(self):
        html = """
        <h3>Round 16, 26 June 2027</h3>
        <h3>Round 17, 27 June 2027</h3>
        <table>
          <tr><th>Session</th><th>Date</th><th>Track time</th></tr>
          <tr><td>Practice 1</td><td>Sat 26 Jun</td><td>09:30 – 10:15</td></tr>
          <tr><td>Qualifying</td><td>Sat 26 Jun</td><td>12:00 – 13:10</td></tr>
          <tr><td>E Prix</td><td>Sat 26 Jun</td><td>17:00 – 18:00</td></tr>
          <tr><td>Practice 2</td><td>Sun 27 Jun</td><td>09:30 – 10:15</td></tr>
        </table>
        """
        etapa = {
            "etapa": 11,
            "circuito": "Madrid",
            "pais": "Espanha",
            "inicio": "25/06/2027",
            "fim": "26/06/2027",
            "sessoes": [
                {"nome": "Corrida (Rodada 16)", "data": "25/06/2027", "horario": "A confirmar"},
                {"nome": "Corrida (Rodada 17)", "data": "26/06/2027", "horario": "A confirmar"},
            ],
        }
        resultado = fe.preencher_sessoes_etapa(etapa, baixar_html=lambda _: html)
        self.assertTrue(resultado)
        self.assertEqual(etapa["inicio"], "26/06/2027")
        self.assertEqual(etapa["fim"], "27/06/2027")
        self.assertEqual(
            etapa["sessoes"],
            [
                {"nome": "Treino Livre 1", "data": "26/06/2027", "horario": "04:30"},
                {"nome": "Classificação", "data": "26/06/2027", "horario": "07:00"},
                {"nome": "Corrida (Rodada 16)", "data": "26/06/2027", "horario": "12:00"},
                {"nome": "Treino Livre 2", "data": "27/06/2027", "horario": "04:30"},
                {"nome": "Corrida (Rodada 17)", "data": "27/06/2027", "horario": "A confirmar"},
            ],
        )

    def test_ignora_programacao_de_rodada_nao_associada_a_etapa(self):
        html = """
        <h3>Round 1, 16 January 2027</h3>
        <table>
          <tr><th>Session</th><th>Date</th><th>Track time</th></tr>
          <tr><td>Practice 1</td><td>Fri 15 Jan</td><td>09:00 – 09:45</td></tr>
          <tr><td>Race</td><td>Sat 16 Jan</td><td>15:00 – 16:00</td></tr>
        </table>
        """
        etapa = {
            "etapa": 6,
            "circuito": "Jeddah",
            "pais": "Arábia Saudita",
            "inicio": "16/04/2027",
            "fim": "16/04/2027",
            "sessoes": [
                {"nome": "Corrida (Rodada 6)", "data": "16/04/2027", "horario": "A confirmar"}
            ],
        }

        resultado = fe.preencher_sessoes_etapa(etapa, baixar_html=lambda _: html)

        self.assertFalse(resultado)
        self.assertEqual(etapa["inicio"], "16/04/2027")
        self.assertEqual(etapa["fim"], "16/04/2027")
        self.assertEqual(
            etapa["sessoes"],
            [{"nome": "Corrida (Rodada 6)", "data": "16/04/2027", "horario": "A confirmar"}],
        )

    def test_nao_mistura_tabelas_de_programacao_separadas(self):
        html = """
        <table>
          <tr><th>Session</th><th>Date</th><th>Track time</th></tr>
          <tr><td>Practice 1</td><td>Sat 06 Feb</td><td>09:00 – 09:45</td></tr>
          <tr><td>Qualifying</td><td>Sat 06 Feb</td><td>10:00 – 11:00</td></tr>
          <tr><td>Race</td><td>Sat 06 Feb</td><td>15:00 – 16:00</td></tr>
        </table>
        <table>
          <tr><th>Session</th><th>Date</th><th>Track time</th></tr>
          <tr><td>Practice 1</td><td>Sat 17 Apr</td><td>09:00 – 09:45</td></tr>
          <tr><td>Race</td><td>Sat 17 Apr</td><td>15:00 – 16:00</td></tr>
        </table>
        """
        sessoes = fe.extrair_sessoes_evento(
            html, 2027, "America/Chicago", [2]
        )
        self.assertEqual(len(sessoes), 3)
        self.assertTrue(all(s["data"] in ("06/02/2027",) for s in sessoes))
        self.assertEqual(sessoes[-1]["nome"], "Corrida (Rodada 2)")

    def test_rejeita_sessao_fora_do_intervalo_da_etapa(self):
        html = """
        <table>
          <tr><th>Session</th><th>Date</th><th>Track time</th></tr>
          <tr><td>Practice 1</td><td>Sat 17 Apr</td><td>09:00 – 09:45</td></tr>
          <tr><td>Race</td><td>Sat 17 Apr</td><td>15:00 – 16:00</td></tr>
        </table>
        """
        with self.assertRaisesRegex(ValueError, "fora do intervalo"):
            fe.extrair_sessoes_evento(
                html, 2027, "Asia/Riyadh", [6],
                data_inicio=fe.date(2027, 4, 16),
                data_fim=fe.date(2027, 4, 16),
            )

    def test_nao_substitui_placeholder_se_pagina_nao_tiver_corrida(self):
        html = """
        <table>
          <tr><th>Session</th><th>Date</th><th>Track time</th></tr>
          <tr><td>Practice 1</td><td>Fri 15 Jan</td><td>16:15 – 17:00</td></tr>
        </table>
        """
        with self.assertRaisesRegex(ValueError, "Nenhuma corrida encontrada"):
            fe.extrair_sessoes_evento(html, 2027, "America/Mexico_City", 1)

    def test_etapa_brands_hatch_usa_slug_oficial_great_britain(self):
        etapa = {
            "etapa": 9,
            "circuito": "Brands Hatch",
            "pais": "Reino Unido",
            "inicio": "29/05/2027",
            "fim": "29/05/2027",
            "sessoes": [
                {"nome": "Corrida (Rodada 12)", "data": "29/05/2027", "horario": "A confirmar"}
            ],
        }
        urls = []

        def baixar(url):
            urls.append(url)
            return """
            <table>
              <tr><th>Session</th><th>Date</th><th>Track time</th></tr>
              <tr><td>Race</td><td>Sat 29 May</td><td>15:00 – 16:00</td></tr>
            </table>
            """

        resultado = fe.preencher_sessoes_etapa(etapa, baixar_html=baixar)

        self.assertTrue(resultado)
        self.assertEqual(urls, ["https://www.fiaformulae.com/en/great-britain"])
        self.assertEqual(etapa["sessoes"][0]["nome"], "Corrida (Rodada 12)")


class TodasEtapasFuturasTest(unittest.TestCase):
    def test_consulta_todas_as_etapas_futuras_sem_parar_na_primeira(self):
        etapas = [
            {
                "etapa": 1, "circuito": "Cidade do México", "pais": "México",
                "inicio": "15/01/2027", "fim": "16/01/2027",
                "sessoes": [
                    {"nome": "Corrida (Rodada 1)", "data": "16/01/2027", "horario": "A confirmar"}
                ],
            },
            {
                "etapa": 2, "circuito": "Austin", "pais": "Estados Unidos",
                "inicio": "06/02/2027", "fim": "06/02/2027",
                "sessoes": [
                    {"nome": "Corrida (Rodada 2)", "data": "06/02/2027", "horario": "A confirmar"}
                ],
            },
        ]
        html_austin = """
        <table>
          <tr><th>Session</th><th>Date</th><th>Track time</th></tr>
          <tr><td>Practice 1</td><td>Sat 06 Feb</td><td>09:00 – 09:45</td></tr>
          <tr><td>Qualifying</td><td>Sat 06 Feb</td><td>10:00 – 11:00</td></tr>
          <tr><td>Race</td><td>Sat 06 Feb</td><td>15:00 – 16:00</td></tr>
        </table>
        """
        urls = []

        def baixar(url):
            urls.append(url)
            if url.endswith("/mexicocity"):
                return SessoesOficiaisEventoTest.HTML_MEXICO
            if url.endswith("/austin"):
                return html_austin
            raise AssertionError(f"URL inesperada: {url}")

        resultado = fe.preencher_sessoes_eventos(
            etapas, hoje=fe.date(2027, 1, 1), baixar_html=baixar
        )

        self.assertTrue(resultado)
        self.assertEqual(
            urls,
            [
                "https://www.fiaformulae.com/en/mexicocity",
                "https://www.fiaformulae.com/en/austin",
            ],
        )
        self.assertEqual(etapas[0]["sessoes"][-1]["horario"], "18:05")
        self.assertEqual(etapas[1]["sessoes"][-1]["nome"], "Corrida (Rodada 2)")
        self.assertEqual(etapas[1]["sessoes"][-1]["horario"], "18:00")



class NomesOficiaisDeCircuitosTest(unittest.TestCase):
    HTML_CALENDARIO = """
    <table>
      <tr><th>Round(s)</th><th>Location</th><th>Circuit</th><th>Date(s)</th></tr>
      <tr><td>1 &amp; 2</td><td>Jeddah, Saudi Arabia</td><td>Jeddah Corniche Circuit</td><td>18 &amp; 19 December 2026</td></tr>
      <tr><td>3</td><td>Mexico City, Mexico</td><td>Autódromo Hermanos Rodríguez</td><td>16 January 2027</td></tr>
      <tr><td>4</td><td>Austin, USA</td><td>Circuit of The Americas (COTA)</td><td>06 February 2027</td></tr>
    </table>
    """

    def test_extrai_circuito_por_rodada_incluindo_rodada_dupla(self):
        nomes = fe.extrair_nomes_circuitos(self.HTML_CALENDARIO)
        self.assertEqual(nomes[1], "Jeddah Corniche Circuit")
        self.assertEqual(nomes[2], "Jeddah Corniche Circuit")
        self.assertEqual(nomes[3], "Autódromo Hermanos Rodríguez")
        self.assertEqual(nomes[4], "Circuit of The Americas (COTA)")

    def test_monta_url_da_temporada_mesmo_quando_indice_so_tem_ano_final(self):
        rodadas = [{"data": fe.date(2027, 1, 16)}]
        self.assertEqual(
            fe.url_artigo_circuitos(rodadas),
            "https://www.fiaformulae.com/en/news/races/"
            "season-13-calendar-where-will-formula-e-be-racing-in-202627",
        )

    def test_preserva_nome_anterior_quando_fonte_nao_publica_a_rodada(self):
        rodadas = [
            {"rodada": 1, "cidade": "Jeddah"},
            {"rodada": 2, "cidade": "Jeddah"},
            {"rodada": 3, "cidade": "Cidade do México"},
        ]
        existente = {
            "etapas": [{
                "nome_circuito": "Jeddah Corniche Circuit",
                "sessoes": [
                    {"nome": "Corrida (Rodada 1)"},
                    {"nome": "Corrida (Rodada 2)"},
                ],
            }]
        }
        existente["temporada"] = "2027"
        fe.aplicar_nomes_circuitos(
            rodadas, {3: "Autódromo Hermanos Rodríguez"}, existente, "2027"
        )
        self.assertEqual(
            [r["nome_circuito"] for r in rodadas],
            [
                "Jeddah Corniche Circuit",
                "Jeddah Corniche Circuit",
                "Autódromo Hermanos Rodríguez",
            ],
        )


    def test_nao_reaproveita_nome_de_circuito_da_temporada_anterior(self):
        rodadas = [{"rodada": 1, "cidade": "Nova cidade"}]
        existente = {
            "temporada": "2026",
            "etapas": [{
                "nome_circuito": "Circuito antigo",
                "sessoes": [{"nome": "Corrida (Rodada 1)"}],
            }],
        }
        fe.aplicar_nomes_circuitos(rodadas, {}, existente, "2027")
        self.assertEqual(rodadas[0]["nome_circuito"], "")

    def test_montagem_grava_nome_oficial_sem_substituir_cidade(self):
        rodadas = [{
            "rodada": 3,
            "cidade": "Cidade do México",
            "pais": "México",
            "data": fe.date(2027, 1, 16),
            "nome_circuito": "Autódromo Hermanos Rodríguez",
        }]
        etapa = fe.montar(fe.agrupar_etapas(rodadas))[0]
        self.assertEqual(etapa["circuito"], "Cidade do México")
        self.assertEqual(etapa["nome_circuito"], "Autódromo Hermanos Rodríguez")

    def test_rejeita_circuitos_conflitantes_para_mesma_rodada(self):
        html = """
        <table>
          <tr><th>Round(s)</th><th>Location</th><th>Circuit</th></tr>
          <tr><td>1</td><td>Local A</td><td>Circuito A</td></tr>
          <tr><td>1</td><td>Local B</td><td>Circuito B</td></tr>
        </table>
        """
        with self.assertRaisesRegex(ValueError, "conflitantes"):
            fe.extrair_nomes_circuitos(html)



if __name__ == "__main__":
    unittest.main()
