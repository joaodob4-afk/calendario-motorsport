import importlib.util
import inspect
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
SPEC = importlib.util.spec_from_file_location("fe", ROOT / "atualizar_fe.py")
fe = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(fe)


class AtualizadorFormulaETest(unittest.TestCase):
    def test_atualizador_nao_mescla_horarios_do_json_anterior(self):
        self.assertNotIn("preservar_detalhes_conhecidos", inspect.getsource(fe.main))
        self.assertFalse(hasattr(fe, "preservar_detalhes_conhecidos"))

    def test_mapeia_london_para_brands_hatch(self):
        dados = {
            "itemListElement": [{
                "item": {
                    "name": "R12 London E-Prix",
                    "location": {"address": {"addressCountry": "GB"}},
                    "startDate": "2027-05-29"
                }
            }]
        }
        rodada = fe.extrair_rodadas(dados)[0]
        self.assertEqual(rodada["cidade"], "Brands Hatch")


    def test_preserva_horarios_deslocando_datas_apos_mudanca_da_etapa(self):
        novo = {
            "temporada": "2027",
            "etapas": [{
                "etapa": 1,
                "circuito": "Sanya",
                "pais": "China",
                "inicio": "03/04/2027",
                "fim": "03/04/2027",
                "sessoes": [{
                    "nome": "Corrida (Rodada 5)",
                    "data": "03/04/2027",
                    "horario": "A confirmar",
                }],
            }],
        }
        anterior = {
            "temporada": "2027",
            "etapas": [{
                "etapa": 1,
                "circuito": "Sanya",
                "pais": "China",
                "inicio": "17/04/2027",
                "fim": "17/04/2027",
                "sessoes": [
                    {"nome": "Treino Livre 1", "data": "17/04/2027", "horario": "08:00"},
                    {"nome": "Corrida (Rodada 5)", "data": "17/04/2027", "horario": "15:00"},
                ],
            }],
        }

        preservadas = fe.preservar_sessoes_mesma_temporada(novo, anterior, deslocar_datas=True)

        etapa = novo["etapas"][0]
        treino = next(s for s in etapa["sessoes"] if s["nome"] == "Treino Livre 1")
        corrida = next(s for s in etapa["sessoes"] if "Rodada 5" in s["nome"])
        self.assertEqual(preservadas, 2)
        self.assertEqual(treino["data"], "03/04/2027")
        self.assertEqual(corrida["data"], "03/04/2027")
        self.assertEqual(corrida["horario"], "15:00")
        self.assertEqual(etapa["inicio"], "03/04/2027")
        self.assertEqual(etapa["fim"], "03/04/2027")


    def test_temporada_nova_preserva_apenas_sessoes_ainda_nao_publicadas(self):
        novo = {
            "temporada": "2027",
            "etapas": [{
                "circuito": "Sanya",
                "pais": "China",
                "inicio": "03/04/2027",
                "fim": "03/04/2027",
                "sessoes": [
                    {"nome": "Treino Livre 1", "data": "03/04/2027", "horario": "10:00"},
                    {"nome": "Classificação", "data": "03/04/2027", "horario": "A confirmar"},
                    {"nome": "Corrida", "data": "03/04/2027", "horario": "A confirmar"},
                ],
            }],
        }
        anterior = {
            "temporada": "2026",
            "etapas": [{
                "circuito": "Sanya",
                "pais": "China",
                "inicio": "17/04/2026",
                "fim": "17/04/2026",
                "sessoes": [
                    {"nome": "Treino Livre 1", "data": "17/04/2026", "horario": "08:00"},
                    {"nome": "Classificação", "data": "17/04/2026", "horario": "11:00"},
                    {"nome": "Corrida", "data": "17/04/2026", "horario": "15:00"},
                ],
            }],
        }

        preservadas = fe.preservar_sessoes_temporada_anterior(novo, anterior)
        sessoes = {s["nome"]: s for s in novo["etapas"][0]["sessoes"]}

        self.assertEqual(preservadas, 2)
        self.assertEqual(sessoes["Treino Livre 1"]["horario"], "10:00")
        self.assertFalse(sessoes["Treino Livre 1"].get("provisorio", False))
        self.assertEqual(sessoes["Classificação"]["horario"], "11:00")
        self.assertTrue(sessoes["Classificação"]["provisorio"])
        self.assertEqual(sessoes["Corrida"]["horario"], "15:00")
        self.assertTrue(sessoes["Corrida"]["provisorio"])
        self.assertEqual(sessoes["Classificação"]["data"], "03/04/2027")
        self.assertEqual(sessoes["Corrida"]["data"], "03/04/2027")

    def test_horarios_oficiais_publicados_depois_substituem_provisorios(self):
        novo = {
            "temporada": "2027",
            "etapas": [{
                "circuito": "Sanya",
                "pais": "China",
                "inicio": "03/04/2027",
                "fim": "03/04/2027",
                "sessoes": [
                    {"nome": "Classificação", "data": "03/04/2027", "horario": "11:30"},
                    {"nome": "Corrida", "data": "03/04/2027", "horario": "16:00"},
                ],
            }],
        }
        anterior = {
            "temporada": "2026",
            "etapas": [{
                "circuito": "Sanya",
                "pais": "China",
                "inicio": "17/04/2026",
                "fim": "17/04/2026",
                "sessoes": [
                    {"nome": "Classificação", "data": "17/04/2026", "horario": "11:00"},
                    {"nome": "Corrida", "data": "17/04/2026", "horario": "15:00"},
                ],
            }],
        }

        preservadas = fe.preservar_sessoes_temporada_anterior(novo, anterior)
        sessoes = {s["nome"]: s for s in novo["etapas"][0]["sessoes"]}

        self.assertEqual(preservadas, 0)
        self.assertEqual(sessoes["Classificação"]["horario"], "11:30")
        self.assertEqual(sessoes["Corrida"]["horario"], "16:00")
        self.assertFalse(sessoes["Classificação"].get("provisorio", False))
        self.assertFalse(sessoes["Corrida"].get("provisorio", False))


if __name__ == "__main__":
    unittest.main()
