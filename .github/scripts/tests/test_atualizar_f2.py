"""Testes offline de regressão para descoberta de calendário e sessões da F2."""
# A localização dinâmica deve vir exclusivamente do JSON-LD oficial.
import importlib.util
import unittest
from unittest.mock import patch
from datetime import date, timedelta
from pathlib import Path

RAIZ = Path(__file__).resolve().parents[3]
SCRIPT = RAIZ / ".github" / "scripts" / "atualizar_f2.py"
SPEC = importlib.util.spec_from_file_location("atualizar_f2", SCRIPT)
f2 = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(f2)


class AtualizadorF2SessoesTest(unittest.TestCase):
    def test_ordenacao_cronologica_e_sessoes_de_um_fim_de_semana_normal(self):
        subs = [
            {"name": "Race - Feature", "startDate": "2026-03-08T00:25:00Z"},
            {"name": "Qualifying", "startDate": "2026-03-06T03:55:00Z"},
            {"name": "Race - Sprint", "startDate": "2026-03-07T03:10:00Z"},
            {"name": "Practice", "startDate": "2026-03-06T00:00:00Z"},
        ]
        sessoes = f2.traduzir_sessoes(subs)
        self.assertEqual(
            [nome for nome, _ in sessoes],
            ["Treino Livre", "Classificação", "Corrida Sprint", "Corrida Feature"],
        )
        self.assertEqual(sessoes, sorted(sessoes, key=lambda item: item[1]))

    def test_preserva_as_duas_corridas_feature_no_formato_expandido(self):
        subs = [
            {"name": "Race", "startDate": "2026-09-26T07:00:00Z"},
            {"name": "Race", "startDate": "2026-09-25T04:15:00Z"},
            {"name": "Race", "startDate": "2026-09-25T10:15:00Z"},
        ]
        sessoes = f2.traduzir_sessoes(subs)
        self.assertEqual(
            [nome for nome, _ in sessoes],
            ["Corrida Sprint", "Corrida Feature 1", "Corrida Feature 2"],
        )

    def test_parser_aceita_slug_da_temporada_atual(self):
        temporada = f2.TEMPORADA_ATUAL
        html = f'<a href="/en/racing/{temporada}/melbourne">Melbourne</a>'
        self.assertEqual(f2.listar_slugs(html, temporada), ["melbourne"])

    def test_descobre_temporada_atual_pela_url_final_da_rota_estavel(self):
        from unittest.mock import patch
        temporada_atual = f2.TEMPORADA_ATUAL
        html_atual = f'<a href="/en/racing/{temporada_atual}/melbourne">Melbourne</a>'
        with patch.object(f2, "ler_existente", return_value={}), patch.object(
            f2,
            "baixar_com_url",
            side_effect=[
                (html_atual, f"https://www.fiaformula2.com/en/racing/{temporada_atual}"),
                (html_atual, f"https://www.fiaformula2.com/en/racing/{temporada_atual}"),
            ],
        ):
            temporada, slugs = f2.descobrir_calendario()
        self.assertEqual(temporada, temporada_atual)
        self.assertEqual(slugs, ["melbourne"])


    def test_descarta_indice_instavel_e_tenta_rota_alternativa(self):
        from unittest.mock import patch
        temporada = f2.TEMPORADA_ATUAL
        parcial = f'<a href="/en/racing/{temporada}/melbourne">Melbourne</a>'
        completo = parcial + f'<a href="/en/racing/{temporada}/monza">Monza</a>'
        url_final = f"https://www.fiaformula2.com/en/racing/{temporada}"
        with patch.object(f2, "ler_existente", return_value={}), patch.object(
            f2,
            "baixar_com_url",
            side_effect=[
                (parcial, url_final),
                (completo, url_final),
                (completo, url_final),
                (completo, url_final),
            ],
        ):
            ano, slugs = f2.descobrir_calendario()
        self.assertEqual(ano, temporada)
        self.assertEqual(slugs, ["melbourne", "monza"])


    def test_indice_atual_instavel_nao_faz_fallback_para_temporada_anterior(self):
        from unittest.mock import patch
        temporada = f2.TEMPORADA_ATUAL
        parcial = f'<a href="/en/racing/{temporada}/melbourne">Melbourne</a>'
        completo = parcial + f'<a href="/en/racing/{temporada}/monza">Monza</a>'
        url_final = f"https://www.fiaformula2.com/en/racing/{temporada}"
        with patch.object(f2, "ler_existente", return_value={}), patch.object(
            f2,
            "baixar_com_url",
            side_effect=[
                (parcial, url_final), (completo, url_final),
                (parcial, url_final), (completo, url_final),
            ],
        ) as baixar:
            ano, slugs = f2.descobrir_calendario()
        self.assertIsNone(ano)
        self.assertEqual(slugs, [])
        self.assertEqual(baixar.call_count, 4)

    def test_aceita_etapa_com_duas_sessoes_publicadas(self):
        html = '<script type="application/ld+json">{"subEvent":[{"name":"Practice","startDate":"2026-03-06T00:00:00Z"},{"name":"Race","startDate":"2026-03-08T00:25:00Z"}]}</script>'
        etapa = f2.montar_etapa("sakhir", html)
        self.assertEqual([s["nome"] for s in etapa["sessoes"]], ["Treino Livre", "Corrida Feature"])

    def test_aceita_programacao_parcial_sem_corrida_publicada(self):
        html = '<script type="application/ld+json">{"subEvent":[{"name":"Practice","startDate":"2026-03-06T00:00:00Z"},{"name":"Qualifying","startDate":"2026-03-07T00:00:00Z"}]}</script>'
        etapa = f2.montar_etapa("sakhir", html)
        self.assertEqual(
            [sessao["nome"] for sessao in etapa["sessoes"]],
            ["Treino Livre", "Classificação"],
        )

    def test_avisa_sem_recusar_duas_sessoes_no_mesmo_instante(self):
        from datetime import datetime, timezone
        instante = datetime(2026, 9, 25, 10, 0, tzinfo=timezone.utc)
        avisos = f2.avisos_de_horario(
            "baku", [("Corrida Sprint", instante), ("Corrida Feature", instante)]
        )
        self.assertEqual(len(avisos), 1)
        self.assertIn("mesmo horário de Brasília", avisos[0])

    def test_sessoes_no_mesmo_horario_nao_impedem_a_atualizacao(self):
        html = '<script type="application/ld+json">{"subEvent":[{"name":"Practice","startDate":"2026-03-06T00:00:00Z"},{"name":"Qualifying","startDate":"2026-03-06T00:00:00Z"},{"name":"Race","startDate":"2026-03-08T00:25:00Z"}]}</script>'
        etapa = f2.montar_etapa("sakhir", html)
        self.assertEqual(len(etapa["sessoes"]), 3)

    def test_sessao_desconhecida_mantem_o_nome_original(self):
        subs = [
            {"name": "Practice", "startDate": "2026-03-06T00:00:00Z"},
            {"name": "Pit Lane Walk", "startDate": "2026-03-06T05:00:00Z"},
        ]
        self.assertEqual(
            [nome for nome, _ in f2.traduzir_sessoes(subs)],
            ["Treino Livre", "Pit Lane Walk"],
        )

    def test_etapa_sem_sessoes_usa_intervalo_oficial_da_fia(self):
        etapa = f2.montar_etapa(
            "jeddah", "<html></html>", ("2027-03-19", "2027-03-21")
        )
        self.assertEqual(etapa["inicio"], "19/03/2027")
        self.assertEqual(etapa["fim"], "21/03/2027")
        self.assertEqual(etapa["sessoes"], [])

    def test_pagina_individual_indisponivel_usa_datas_oficiais(self):
        with patch.object(f2, "obter_leitura_confirmada", side_effect=RuntimeError("HTTP 404")):
            etapa = f2.obter_etapa_confirmada("jeddah", 2027)
        self.assertEqual(etapa["inicio"], "19/03/2027")
        self.assertEqual(etapa["fim"], "21/03/2027")
        self.assertEqual(etapa["sessoes"], [])

    def test_calendario_oficial_2027_tem_quantidade_e_datas_confirmadas(self):
        itens = f2.calendario_oficial("F2", 2027)
        self.assertEqual(len(itens), 14)
        jeddah = next(item for item in itens if item["slug"] == "jeddah")
        self.assertEqual((jeddah["inicio"], jeddah["fim"]), ("2027-03-19", "2027-03-21"))

    def test_etapa_sem_sessoes_continua_sendo_recusada(self):
        with self.assertRaisesRegex(ValueError, "nenhuma sessão encontrada"):
            f2.montar_etapa("sakhir", "<html></html>")

    def test_nova_etapa_usa_localizacao_oficial_do_jsonld(self):
        html = '''<script type="application/ld+json">{"name":"NEW GRAND PRIX","location":{"@type":"City","name":"Nova Cidade","address":"Nova Cidade, Novo País"},"subEvent":[{"name":"Practice","startDate":"2026-03-06T00:00:00Z"},{"name":"Race","startDate":"2026-03-08T00:25:00Z"}]}</script>'''
        etapa = f2.montar_etapa("nova-etapa", html)
        self.assertEqual(etapa["circuito"], "Nova Cidade")
        self.assertEqual(etapa["pais"], "Novo País")
        self.assertEqual(len(etapa["sessoes"]), 2)


    def test_nova_etapa_aceita_endereco_postal_address(self):
        html = '''<script type="application/ld+json">{"location":{"name":"Novo Circuito","address":{"@type":"PostalAddress","addressLocality":"Nova Cidade","addressRegion":"Região","addressCountry":{"@type":"Country","name":"Novo País"}}},"subEvent":[{"name":"Practice","startDate":"2026-03-06T00:00:00Z"},{"name":"Race","startDate":"2026-03-08T00:25:00Z"}]}</script>'''
        etapa = f2.montar_etapa("novo-circuito", html)
        self.assertEqual(etapa["circuito"], "Novo Circuito")
        self.assertEqual(etapa["pais"], "Novo País")

    def test_nova_etapa_recusa_postal_address_sem_pais(self):
        html = '''<script type="application/ld+json">{"location":{"name":"Novo Circuito","address":{"addressLocality":"Nova Cidade"}},"subEvent":[{"name":"Practice","startDate":"2026-03-06T00:00:00Z"}]}</script>'''
        with self.assertRaisesRegex(ValueError, "localização oficial"):
            f2.montar_etapa("novo-circuito", html)

    def test_nova_etapa_sem_pais_identificavel_e_recusada(self):
        html = '''<script type="application/ld+json">{"location":{"name":"Nova Cidade","address":"Nova Cidade"},"subEvent":[{"name":"Practice","startDate":"2026-03-06T00:00:00Z"}]}</script>'''
        with self.assertRaisesRegex(ValueError, "localização oficial"):
            f2.montar_etapa("nova-etapa", html)

    def test_extrai_subevent_de_lista_jsonld(self):
        html = (
            '<script type="application/ld+json">'
            '[{"@type":"WebPage"},{"@type":"Event","subEvent":'
            '[{"name":"Practice","startDate":"2026-03-06T00:00:00Z"}]}]'
            '</script>'
        )
        self.assertEqual(f2.sub_eventos(html), [
            {"name": "Practice", "startDate": "2026-03-06T00:00:00Z"}
        ])

    def test_extrai_subevent_de_grafo_jsonld_aninhado(self):
        html = (
            '<script type="application/ld+json">'
            '{"@context":"https://schema.org","@graph":['
            '{"@type":"WebPage","name":"Calendário"},'
            '{"@type":"Event","subEvent":['
            '{"name":"Qualifying","startDate":"2026-03-06T03:55:00Z"}]}]}'
            '</script>'
        )
        self.assertEqual(f2.sub_eventos(html), [
            {"name": "Qualifying", "startDate": "2026-03-06T03:55:00Z"}
        ])



    def test_confirma_pagina_individual_em_duas_leituras(self):
        from unittest.mock import patch
        html = '<script type="application/ld+json">{"subEvent":[{"name":"Practice","startDate":"2026-03-06T00:00:00Z"},{"name":"Race","startDate":"2026-03-08T00:25:00Z"}]}</script>'
        with patch.object(f2, "baixar", side_effect=[html, html]) as baixar:
            etapa = f2.obter_etapa_confirmada("sakhir", 2026)
        self.assertEqual(len(etapa["sessoes"]), 2)
        self.assertEqual(baixar.call_count, 2)

    def test_rejeita_pagina_individual_instavel(self):
        from unittest.mock import patch
        parcial = '<script type="application/ld+json">{"subEvent":[{"name":"Practice","startDate":"2026-03-06T00:00:00Z"}]}</script>'
        completa = '<script type="application/ld+json">{"subEvent":[{"name":"Practice","startDate":"2026-03-06T00:00:00Z"},{"name":"Race","startDate":"2026-03-08T00:25:00Z"}]}</script>'
        with patch.object(f2, "baixar", side_effect=[parcial, completa]):
            with self.assertRaisesRegex(ValueError, "leituras consecutivas"):
                f2.obter_etapa_confirmada("sakhir", 2026)

if __name__ == "__main__":
    unittest.main()


class DescobertaProximaTemporadaF2Test(unittest.TestCase):
    def test_consulta_proxima_temporada_apos_fim_confirmado_da_atual(self):
        from unittest.mock import patch

        ano = f2.TEMPORADA_ATUAL
        html = f'<a href="/en/racing/{ano + 1}/melbourne">Melbourne</a>'
        cache = {"temporada": ano, "etapas": [{"inicio": "01/03/2026", "fim": (date.today() - timedelta(days=2)).strftime("%d/%m/%Y")}]}
        url_final = f"https://www.fiaformula2.com/en/racing/{ano + 1}"
        with patch.object(f2, "ler_existente", return_value=cache), patch.object(
            f2, "baixar_com_url", side_effect=[(html, url_final), (html, url_final)]
        ):
            temporada, slugs = f2.descobrir_calendario()
        self.assertEqual(temporada, ano + 1)
        self.assertEqual(slugs, ["melbourne"])


class CacheTemporadaFuturaF2Test(unittest.TestCase):
    def test_nao_regride_para_temporada_corrente_com_cache_futuro_oficial(self):
        ano = f2.TEMPORADA_ATUAL + 1
        html = f'<a href="/en/racing/{ano}/melbourne">Melbourne</a>'
        url_final = f"https://www.fiaformula2.com/en/racing/{ano}"
        cache = {"temporada": ano, "etapas": []}
        with patch.object(f2, "ler_existente", return_value=cache), patch.object(
            f2, "baixar_com_url", side_effect=[(html, url_final), (html, url_final)]
        ):
            temporada, slugs = f2.descobrir_calendario()
        self.assertEqual(temporada, ano)
        self.assertEqual(slugs, ["melbourne"])
