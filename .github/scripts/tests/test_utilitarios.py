import importlib.util
import json
import tempfile
import unittest
from datetime import date
import urllib.error
from pathlib import Path
from unittest.mock import MagicMock, patch

ROOT = Path(__file__).resolve().parents[1]
SPEC = importlib.util.spec_from_file_location("utilitarios", ROOT / "utilitarios.py")
u = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(u)


def resposta(corpo: bytes):
    r = MagicMock()
    r.read.return_value = corpo
    r.__enter__.return_value = r
    return r


class ConfirmacaoLeituraTest(unittest.TestCase):
    def test_devolve_segunda_leitura_quando_as_assinaturas_coincidem(self):
        leituras = iter([{"etapas": [1]}, {"etapas": [1]}])
        chamadas = []

        def obter():
            chamadas.append(True)
            return next(leituras)

        resultado = u.obter_leitura_confirmada(
            obter, lambda dados: tuple(dados["etapas"]), "fonte teste"
        )

        self.assertEqual(resultado, {"etapas": [1]})
        self.assertEqual(len(chamadas), 2)

    def test_rejeita_leituras_com_estruturas_diferentes(self):
        leituras = iter([{"etapas": [1, 2]}, {"etapas": [1]}])

        with self.assertRaisesRegex(ValueError, "fonte teste"):
            u.obter_leitura_confirmada(
                lambda: next(leituras),
                lambda dados: tuple(dados["etapas"]),
                "fonte teste",
            )


class BaixarTest(unittest.TestCase):
    def test_texto_com_uma_tentativa_nao_espera_e_repassa_o_erro(self):
        erro = urllib.error.HTTPError("http://x", 404, "nao existe", {}, None)
        with patch.object(u.urllib.request, "urlopen", side_effect=erro) as abrir, \
                patch.object(u.time, "sleep") as dormir:
            with self.assertRaises(urllib.error.HTTPError):
                u.baixar_texto("http://x")
        self.assertEqual(abrir.call_count, 1)
        dormir.assert_not_called()

    def test_tenta_de_novo_e_espera_entre_tentativas(self):
        with patch.object(
            u.urllib.request, "urlopen", side_effect=[OSError("fora"), resposta("olá".encode())]
        ) as abrir, patch.object(u.time, "sleep") as dormir:
            self.assertEqual(u.baixar_texto("http://x", tentativas=3), "olá")
        self.assertEqual(abrir.call_count, 2)
        dormir.assert_called_once_with(2)

    def test_depois_da_ultima_tentativa_nao_dorme_e_levanta(self):
        with patch.object(u.urllib.request, "urlopen", side_effect=OSError("fora")), \
                patch.object(u.time, "sleep") as dormir:
            with self.assertRaises(OSError):
                u.baixar_texto("http://x", tentativas=3)
        self.assertEqual(dormir.call_count, 2)

    def test_json_invalido_conta_como_falha_e_tenta_de_novo(self):
        with patch.object(
            u.urllib.request, "urlopen", side_effect=[resposta(b"<html>"), resposta(b'{"a": 1}')]
        ), patch.object(u.time, "sleep"):
            self.assertEqual(u.baixar_json("http://x"), {"a": 1})


    def test_json_usa_cabecalhos_personalizados(self):
        cabecalhos = {"User-Agent": "CalendarioMotorsport/1.0", "Accept": "application/json"}
        with patch.object(u.urllib.request, "urlopen", return_value=resposta(b'{"ok": true}')), \
                patch.object(u.urllib.request, "Request") as pedido:
            self.assertEqual(u.baixar_json("http://x", cabecalhos=cabecalhos), {"ok": True})
        self.assertEqual(pedido.call_args.kwargs["headers"], cabecalhos)

    def test_cabecalhos_personalizados_sao_usados(self):
        with patch.object(u.urllib.request, "urlopen", return_value=resposta(b"ok")), \
                patch.object(u.urllib.request, "Request") as pedido:
            u.baixar_texto("http://x", cabecalhos={"User-Agent": "teste"})
        self.assertEqual(pedido.call_args.kwargs["headers"], {"User-Agent": "teste"})


class ArquivosTest(unittest.TestCase):
    def test_grava_so_quando_muda(self):
        with tempfile.TemporaryDirectory() as pasta:
            caminho = Path(pasta) / "cal.json"
            dados = {"etapas": [{"sessoes": [1, 2]}], "nome": "Fórmula"}
            self.assertTrue(u.gravar_se_mudou(caminho, dados))
            self.assertFalse(u.gravar_se_mudou(caminho, dados))
            self.assertTrue(u.gravar_se_mudou(caminho, {"etapas": []}))
            self.assertEqual(json.loads(caminho.read_text(encoding="utf-8")), {"etapas": []})

    def test_formato_igual_ao_dos_scripts_antigos(self):
        dados = {"nome": "Fórmula", "x": [1]}
        self.assertEqual(
            u.serializar(dados), json.dumps(dados, ensure_ascii=False, indent=2) + "\n"
        )

    def test_ler_existente_devolve_none_se_ausente_ou_ilegivel(self):
        with tempfile.TemporaryDirectory() as pasta:
            self.assertIsNone(u.ler_existente(Path(pasta) / "nao-existe.json"))
            ruim = Path(pasta) / "ruim.json"
            ruim.write_text("{", encoding="utf-8")
            self.assertIsNone(u.ler_existente(ruim))

    def test_gravacao_atomica_preserva_arquivo_anterior_se_replace_falhar(self):
        with tempfile.TemporaryDirectory() as pasta:
            caminho = Path(pasta) / "cal.json"
            original = u.serializar({"etapas": ["antigas"]})
            caminho.write_text(original, encoding="utf-8")

            with patch.object(u.os, "replace", side_effect=OSError("falha simulada")):
                with self.assertRaisesRegex(OSError, "falha simulada"):
                    u.gravar_se_mudou(caminho, {"etapas": ["novas"]})

            self.assertEqual(caminho.read_text(encoding="utf-8"), original)
            self.assertEqual(list(Path(pasta).iterdir()), [caminho])

    def test_gravacao_atomica_deixa_json_valido(self):
        with tempfile.TemporaryDirectory() as pasta:
            caminho = Path(pasta) / "cal.json"
            self.assertTrue(u.gravar_se_mudou(caminho, {"etapas": [1]}))
            self.assertEqual(json.loads(caminho.read_text(encoding="utf-8")), {"etapas": [1]})
            self.assertEqual(list(Path(pasta).iterdir()), [caminho])

    def test_total_de_sessoes(self):
        dados = {"etapas": [{"sessoes": [1, 2]}, {"sessoes": [3]}, {}]}
        self.assertEqual(u.total_de_sessoes(dados), 3)


class DatasTest(unittest.TestCase):
    def test_parse_utc_e_formatar_data(self):
        self.assertEqual(u.parse_utc("2026-03-06T10:30:00Z").utcoffset().total_seconds(), 0)
        from datetime import date
        self.assertEqual(u.formatar_data(date(2026, 3, 6)), "06/03/2026")


class PreservacaoTemporadaAnteriorTest(unittest.TestCase):
    def test_copia_sessoes_ausentes_e_marca_como_provisorias(self):
        anterior = {
            "temporada": 2025,
            "etapas": [{
                "nome": "British Grand Prix",
                "circuito": "Silverstone",
                "pais": "Reino Unido",
                "inicio": "04/07/2025",
                "sessoes": [
                    {"nome": "Treino Livre 1", "data": "04/07/2025", "horario": "11:30"},
                    {"nome": "Classificação", "data": "05/07/2025", "horario": "15:00"},
                ],
            }],
        }
        novo = {
            "temporada": 2026,
            "etapas": [{
                "nome": "British Grand Prix",
                "circuito": "Silverstone",
                "pais": "Reino Unido",
                "inicio": "03/07/2026",
                "sessoes": [],
            }],
        }

        total = u.preservar_sessoes_temporada_anterior(novo, anterior)

        self.assertEqual(total, 2)
        self.assertEqual(
            novo["etapas"][0]["sessoes"],
            [
                {"nome": "Treino Livre 1", "data": "03/07/2026", "horario": "11:30", "provisorio": True},
                {"nome": "Classificação", "data": "04/07/2026", "horario": "15:00", "provisorio": True},
            ],
        )

    def test_preserva_horarios_de_sessoes_com_nomes_repetidos_por_ocorrencia(self):
        anterior = {
            "temporada": 2025,
            "etapas": [{
                "circuito": "Pista oval", "pais": "Estados Unidos", "inicio": "01/06/2025",
                "sessoes": [
                    {"nome": "Corrida", "data": "01/06/2025", "horario": "14:00"},
                    {"nome": "Corrida", "data": "02/06/2025", "horario": "18:00"},
                ],
            }],
        }
        novo = {
            "temporada": 2026,
            "etapas": [{
                "circuito": "Pista oval", "pais": "Estados Unidos", "inicio": "07/06/2026",
                "sessoes": [
                    {"nome": "Corrida", "data": "07/06/2026", "horario": "A confirmar"},
                    {"nome": "Corrida", "data": "08/06/2026", "horario": "A confirmar"},
                ],
            }],
        }

        total = u.preservar_sessoes_temporada_anterior(novo, anterior)

        sessoes = novo["etapas"][0]["sessoes"]
        self.assertEqual(total, 2)
        self.assertEqual([s["horario"] for s in sessoes], ["14:00", "18:00"])
        self.assertTrue(all(s.get("provisorio") for s in sessoes))

    def test_horario_oficial_atual_tem_prioridade_sobre_o_anterior(self):
        anterior = {
            "temporada": 2025,
            "etapas": [{
                "circuito": "Silverstone", "pais": "Reino Unido", "inicio": "04/07/2025",
                "sessoes": [{"nome": "Corrida", "data": "06/07/2025", "horario": "14:00"}],
            }]
        }
        novo = {
            "temporada": 2026,
            "etapas": [{
                "circuito": "Silverstone", "pais": "Reino Unido", "inicio": "05/07/2026",
                "sessoes": [{"nome": "Corrida", "data": "05/07/2026", "horario": "15:00"}],
            }]
        }

        total = u.preservar_sessoes_temporada_anterior(novo, anterior)

        self.assertEqual(total, 0)
        self.assertEqual(novo["etapas"][0]["sessoes"][0]["horario"], "15:00")
        self.assertNotIn("provisorio", novo["etapas"][0]["sessoes"][0])

    def test_nao_reutiliza_sessoes_que_ja_eram_provisorias(self):
        anterior = {
            "temporada": 2025,
            "etapas": [{
                "circuito": "Silverstone", "pais": "Reino Unido",
                "sessoes": [{"nome": "Corrida", "data": "06/07/2025", "horario": "14:00", "provisorio": True}],
            }]
        }
        novo = {
            "temporada": 2026,
            "etapas": [{
                "circuito": "Silverstone", "pais": "Reino Unido", "sessoes": [],
            }]
        }

        self.assertEqual(u.preservar_sessoes_temporada_anterior(novo, anterior), 0)
        self.assertEqual(novo["etapas"][0]["sessoes"], [])


    def test_nao_reutiliza_sessoes_da_mesma_temporada_quando_fonte_removeu_sessao(self):
        calendario = {
            "temporada": 2026,
            "etapas": [{
                "circuito": "Silverstone", "pais": "Reino Unido",
                "sessoes": [{"nome": "Treino Livre", "data": "03/07/2026", "horario": "11:30"}],
            }],
        }
        novo = {
            "temporada": 2026,
            "etapas": [{
                "circuito": "Silverstone", "pais": "Reino Unido", "sessoes": [],
            }],
        }

        self.assertEqual(u.preservar_sessoes_temporada_anterior(novo, calendario), 0)
        self.assertEqual(novo["etapas"][0]["sessoes"], [])

    def test_nao_associa_duas_etapas_ambiguas_no_mesmo_circuito(self):
        anterior = {
            "temporada": 2025,
            "etapas": [
                {"nome": "Race 1", "circuito": "Milwaukee Mile", "pais": "Estados Unidos",
                 "sessoes": [{"nome": "Corrida", "data": "28/08/2025", "horario": "14:00"}]},
                {"nome": "Race 2", "circuito": "Milwaukee Mile", "pais": "Estados Unidos",
                 "sessoes": [{"nome": "Corrida", "data": "29/08/2025", "horario": "15:00"}]},
            ]
        }
        novo = {
            "temporada": 2026,
            "etapas": [{
                "circuito": "Milwaukee Mile", "pais": "Estados Unidos", "sessoes": [],
            }]
        }

        self.assertEqual(u.preservar_sessoes_temporada_anterior(novo, anterior), 0)
        self.assertEqual(novo["etapas"][0]["sessoes"], [])



class PreservacaoMesmaTemporadaTest(unittest.TestCase):
    def test_recupera_sessoes_omitidas_e_horario_pendente(self):
        anterior = {
            "temporada": 2027,
            "etapas": [{
                "circuito": "Cidade do México", "pais": "México", "inicio": "15/01/2027",
                "sessoes": [
                    {"nome": "Treino Livre 1", "data": "15/01/2027", "horario": "19:15"},
                    {"nome": "Treino Livre 2", "data": "16/01/2027", "horario": "10:30"},
                    {"nome": "Classificação", "data": "16/01/2027", "horario": "13:00"},
                    {"nome": "Corrida (Rodada 1)", "data": "16/01/2027", "horario": "18:05"},
                ],
            }],
        }
        novo = {
            "temporada": "2027",
            "etapas": [{
                "circuito": "Cidade do México", "pais": "México", "inicio": "15/01/2027",
                "fim": "15/01/2027",
                "sessoes": [
                    {"nome": "Corrida (Rodada 1)", "data": "15/01/2027", "horario": "A confirmar"}
                ],
            }],
        }

        total = u.preservar_sessoes_mesma_temporada(novo, anterior)
        sessoes = novo["etapas"][0]["sessoes"]

        self.assertEqual(total, 4)
        self.assertEqual(
            [s["nome"] for s in sessoes],
            ["Corrida (Rodada 1)", "Treino Livre 1", "Treino Livre 2", "Classificação"],
        )
        self.assertEqual(sessoes[0]["horario"], "18:05")
        # A data publicada pela fonte atual é mantida, mesmo que fique antes
        # das demais sessões antigas recuperadas provisoriamente.
        self.assertEqual(sessoes[0]["data"], "15/01/2027")
        self.assertEqual(novo["etapas"][0]["fim"], "16/01/2027")
        self.assertTrue(all(s.get("provisorio") for s in sessoes))

    def test_data_de_sessao_omitida_na_mesma_temporada_nao_e_deslocada(self):
        anterior = {
            "temporada": 2027,
            "etapas": [{
                "circuito": "Pista", "pais": "Estados Unidos", "inicio": "30/05/2027",
                "fim": "31/05/2027",
                "sessoes": [
                    {"nome": "Treino Livre", "data": "30/05/2027", "horario": "17:00"},
                    {"nome": "Corrida", "data": "31/05/2027", "horario": "20:00"},
                ],
            }],
        }
        novo = {
            "temporada": 2027,
            "etapas": [{
                "circuito": "Pista", "pais": "Estados Unidos", "inicio": "31/05/2027",
                "fim": "31/05/2027",
                "sessoes": [
                    {"nome": "Corrida", "data": "31/05/2027", "horario": "A confirmar"},
                ],
            }],
        }

        total = u.preservar_sessoes_mesma_temporada(novo, anterior)

        self.assertEqual(total, 2)
        self.assertEqual(novo["etapas"][0]["sessoes"][0]["data"], "30/05/2027")
        self.assertEqual(novo["etapas"][0]["sessoes"][1]["data"], "31/05/2027")
        self.assertEqual(novo["etapas"][0]["inicio"], "30/05/2027")

    def test_horario_provisorio_nao_substitui_data_oficial_atual(self):
        anterior = {
            "temporada": 2027,
            "etapas": [{
                "circuito": "Pista", "pais": "Estados Unidos", "inicio": "30/05/2027",
                "sessoes": [{
                    "nome": "Corrida", "data": "30/05/2027", "horario": "20:00"
                }],
            }],
        }
        novo = {
            "temporada": 2027,
            "etapas": [{
                "circuito": "Pista", "pais": "Estados Unidos", "inicio": "31/05/2027",
                "sessoes": [{
                    "nome": "Corrida", "data": "31/05/2027", "horario": "A confirmar"
                }],
            }],
        }

        total = u.preservar_sessoes_mesma_temporada(novo, anterior)

        sessao = novo["etapas"][0]["sessoes"][0]
        self.assertEqual(total, 1)
        self.assertEqual(sessao["horario"], "20:00")
        self.assertEqual(sessao["data"], "31/05/2027")
        self.assertTrue(sessao["provisorio"])

    def test_horario_provisorio_preenche_data_quando_fonte_nao_informou(self):
        anterior = {
            "temporada": 2027,
            "etapas": [{
                "circuito": "Pista", "pais": "Estados Unidos", "inicio": "30/05/2027",
                "sessoes": [{
                    "nome": "Corrida", "data": "30/05/2027", "horario": "20:00"
                }],
            }],
        }
        novo = {
            "temporada": 2027,
            "etapas": [{
                "circuito": "Pista", "pais": "Estados Unidos", "inicio": "31/05/2027",
                "sessoes": [{
                    "nome": "Corrida", "data": "", "horario": "A confirmar"
                }],
            }],
        }

        u.preservar_sessoes_mesma_temporada(novo, anterior)

        sessao = novo["etapas"][0]["sessoes"][0]
        self.assertEqual(sessao["data"], "30/05/2027")
        self.assertEqual(sessao["horario"], "20:00")

    def test_horario_oficial_atual_tem_prioridade(self):
        anterior = {
            "temporada": 2027,
            "etapas": [{
                "circuito": "Austin", "pais": "Estados Unidos", "inicio": "05/03/2027",
                "sessoes": [{"nome": "Corrida", "data": "07/03/2027", "horario": "15:00"}],
            }],
        }
        novo = {
            "temporada": 2027,
            "etapas": [{
                "circuito": "Austin", "pais": "Estados Unidos", "inicio": "05/03/2027",
                "sessoes": [{"nome": "Corrida", "data": "07/03/2027", "horario": "16:00"}],
            }],
        }

        self.assertEqual(u.preservar_sessoes_mesma_temporada(novo, anterior), 0)
        self.assertEqual(novo["etapas"][0]["sessoes"][0]["horario"], "16:00")
        self.assertNotIn("provisorio", novo["etapas"][0]["sessoes"][0])

    def test_nao_reutiliza_sessoes_de_outra_temporada(self):
        anterior = {
            "temporada": 2026,
            "etapas": [{
                "circuito": "Austin", "pais": "Estados Unidos",
                "sessoes": [{"nome": "Corrida", "data": "07/03/2026", "horario": "15:00"}],
            }],
        }
        novo = {
            "temporada": 2027,
            "etapas": [{
                "circuito": "Austin", "pais": "Estados Unidos", "sessoes": [],
            }],
        }

        self.assertEqual(u.preservar_sessoes_mesma_temporada(novo, anterior), 0)
        self.assertEqual(novo["etapas"][0]["sessoes"], [])

    def test_preserva_doubleheader_ambiguo_sem_misturar_sessoes(self):
        anterior = {
            "temporada": 2027,
            "etapas": [
                {"nome": "Corrida 1", "circuito": "Milwaukee Mile", "pais": "Estados Unidos",
                 "inicio": "28/08/2027", "sessoes": [
                     {"nome": "Corrida", "data": "28/08/2027", "horario": "14:00"}
                 ]},
                {"nome": "Corrida 2", "circuito": "Milwaukee Mile", "pais": "Estados Unidos",
                 "inicio": "29/08/2027", "sessoes": [
                     {"nome": "Corrida", "data": "29/08/2027", "horario": "15:00"}
                 ]},
            ],
        }
        novo = {
            "temporada": 2027,
            "etapas": [{
                "circuito": "Milwaukee Mile", "pais": "Estados Unidos", "sessoes": [],
            }],
        }

        total = u.preservar_sessoes_mesma_temporada(novo, anterior)

        self.assertEqual(total, 2)
        self.assertEqual(len(novo["etapas"]), 3)
        etapa_sem_identidade = next(e for e in novo["etapas"] if not e.get("nome"))
        self.assertEqual(etapa_sem_identidade["sessoes"], [])
        preservadas = [e for e in novo["etapas"] if e.get("nome")]
        self.assertEqual({e["nome"] for e in preservadas}, {"Corrida 1", "Corrida 2"})
        self.assertTrue(all(e["provisorio"] for e in preservadas))

    def test_reinsere_etapa_omitida_na_mesma_temporada(self):
        anterior = {
            "temporada": 2027,
            "etapas": [
                {
                    "nome": "GP do Bahrein", "circuito": "Sakhir", "pais": "Bahrein",
                    "inicio": "01/03/2027", "fim": "02/03/2027",
                    "sessoes": [
                        {"nome": "Treino Livre", "data": "01/03/2027", "horario": "10:00"},
                        {"nome": "Corrida", "data": "02/03/2027", "horario": "14:00"},
                    ],
                },
                {
                    "nome": "GP da Arábia Saudita", "circuito": "Jeddah", "pais": "Arábia Saudita",
                    "inicio": "08/03/2027", "fim": "09/03/2027",
                    "sessoes": [
                        {"nome": "Treino Livre", "data": "08/03/2027", "horario": "12:00"},
                        {"nome": "Corrida", "data": "09/03/2027", "horario": "16:00"},
                    ],
                },
                {
                    "nome": "GP da Austrália", "circuito": "Albert Park", "pais": "Austrália",
                    "inicio": "15/03/2027", "fim": "16/03/2027",
                    "sessoes": [
                        {"nome": "Treino Livre", "data": "15/03/2027", "horario": "10:00"},
                        {"nome": "Corrida", "data": "16/03/2027", "horario": "14:00"},
                    ],
                },
            ],
        }
        novo = {
            "temporada": 2027,
            "etapas": [
                {
                    "nome": "GP do Bahrein", "circuito": "Sakhir", "pais": "Bahrein",
                    "inicio": "01/03/2027", "fim": "02/03/2027",
                    "sessoes": [{"nome": "Corrida", "data": "02/03/2027", "horario": "14:00"}],
                },
                {
                    "nome": "GP da Austrália", "circuito": "Albert Park", "pais": "Austrália",
                    "inicio": "15/03/2027", "fim": "16/03/2027",
                    "sessoes": [{"nome": "Corrida", "data": "16/03/2027", "horario": "14:00"}],
                },
            ],
        }

        total = u.preservar_sessoes_mesma_temporada(novo, anterior)

        # Duas sessões ausentes nas etapas atuais e duas da etapa Jeddah recuperada.
        self.assertEqual(total, 4)
        self.assertEqual(len(novo["etapas"]), 3)
        jeddah = next(e for e in novo["etapas"] if e["circuito"] == "Jeddah")
        self.assertTrue(jeddah["provisorio"])
        self.assertEqual([s["nome"] for s in jeddah["sessoes"]], ["Treino Livre", "Corrida"])
        self.assertTrue(all(s["provisorio"] for s in jeddah["sessoes"]))


class PreservacaoF1Test(unittest.TestCase):
    def test_preserva_sessao_por_circuito_e_ajusta_data_da_temporada(self):
        anterior = {"MRData": {"RaceTable": {"Races": [{
            "date": "2025-07-06",
            "time": "14:00:00Z",
            "Circuit": {"circuitId": "silverstone", "circuitName": "Silverstone", "Location": {"country": "UK"}},
            "FirstPractice": {"date": "2025-07-04", "time": "11:30:00Z"},
        }]}}}
        novo = {"MRData": {"RaceTable": {"Races": [{
            "date": "2026-07-05",
            "Circuit": {"circuitId": "silverstone", "circuitName": "Silverstone", "Location": {"country": "UK"}},
        }]}}}

        total = u.preservar_horarios_f1_temporada_anterior(novo, anterior)

        corrida = novo["MRData"]["RaceTable"]["Races"][0]
        self.assertEqual(total, 2)
        self.assertEqual(corrida["time"], "14:00:00Z")
        self.assertTrue(corrida["time_provisorio"])
        self.assertEqual(corrida["FirstPractice"]["date"], "2026-07-03")
        self.assertTrue(corrida["FirstPractice"]["provisorio"])

    def test_preserva_sessoes_omitidas_na_mesma_temporada(self):
        calendario = {"MRData": {"RaceTable": {"season": "2026", "Races": [{
            "date": "2026-07-05",
            "time": "14:00:00Z",
            "Circuit": {"circuitId": "silverstone", "circuitName": "Silverstone", "Location": {"country": "UK"}},
            "FirstPractice": {"date": "2026-07-03", "time": "11:30:00Z"},
            "Qualifying": {"date": "2026-07-04", "time": "15:00:00Z"},
        }]}}}
        novo = {"MRData": {"RaceTable": {"season": "2026", "Races": [{
            "date": "2026-07-05",
            "Circuit": {"circuitId": "silverstone", "circuitName": "Silverstone", "Location": {"country": "UK"}},
            "FirstPractice": {"date": "2026-07-03"},
        }]}}}

        total = u.preservar_horarios_f1_mesma_temporada(novo, calendario)

        corrida = novo["MRData"]["RaceTable"]["Races"][0]
        self.assertEqual(total, 3)
        self.assertEqual(corrida["time"], "14:00:00Z")
        self.assertTrue(corrida["time_provisorio"])
        self.assertEqual(corrida["FirstPractice"]["time"], "11:30:00Z")
        self.assertEqual(corrida["FirstPractice"]["date"], "2026-07-03")
        self.assertEqual(corrida["Qualifying"]["time"], "15:00:00Z")
        self.assertTrue(corrida["Qualifying"]["provisorio"])

    def test_preserva_corrida_omitida_na_mesma_temporada(self):
        calendario = {"MRData": {"RaceTable": {"season": "2026", "Races": [
            {
                "date": "2026-03-01", "time": "14:00:00Z",
                "Circuit": {"circuitId": "bahrain", "circuitName": "Bahrain", "Location": {"country": "Bahrain"}},
            },
            {
                "date": "2026-03-08", "time": "14:00:00Z",
                "Circuit": {"circuitId": "jeddah", "circuitName": "Jeddah", "Location": {"country": "Saudi Arabia"}},
                "FirstPractice": {"date": "2026-03-06", "time": "12:00:00Z"},
            },
        ]}}}
        novo = {"MRData": {"RaceTable": {"season": "2026", "Races": [
            {
                "date": "2026-03-01", "time": "14:00:00Z",
                "Circuit": {"circuitId": "bahrain", "circuitName": "Bahrain", "Location": {"country": "Bahrain"}},
            },
        ]}}}

        total = u.preservar_horarios_f1_mesma_temporada(novo, calendario)

        corridas = novo["MRData"]["RaceTable"]["Races"]
        self.assertEqual(len(corridas), 2)
        jeddah = next(c for c in corridas if c["Circuit"]["circuitId"] == "jeddah")
        self.assertTrue(jeddah["provisorio"])
        self.assertTrue(jeddah["time_provisorio"])
        self.assertTrue(jeddah["FirstPractice"]["provisorio"])
        self.assertGreater(total, 0)

    def test_horario_atual_da_f1_nao_e_substituido(self):
        anterior = {"MRData": {"RaceTable": {"Races": [{
            "date": "2025-07-06",
            "Circuit": {"circuitId": "silverstone", "circuitName": "Silverstone", "Location": {"country": "UK"}},
            "FirstPractice": {"date": "2025-07-04", "time": "11:30:00Z"},
        }]}}}
        novo = {"MRData": {"RaceTable": {"Races": [{
            "date": "2026-07-05",
            "Circuit": {"circuitId": "silverstone", "circuitName": "Silverstone", "Location": {"country": "UK"}},
            "FirstPractice": {"date": "2026-07-03", "time": "12:00:00Z"},
        }]}}}

        self.assertEqual(u.preservar_horarios_f1_temporada_anterior(novo, anterior), 0)
        self.assertEqual(
            novo["MRData"]["RaceTable"]["Races"][0]["FirstPractice"]["time"],
            "12:00:00Z",
        )


class CoberturaEtapasFuturasTest(unittest.TestCase):
    def identidade(self, etapa):
        return (etapa.get("circuito"), etapa.get("pais"))

    def test_recusa_indice_que_omite_etapa_ainda_futura(self):
        anterior = {
            "temporada": 2026,
            "etapas": [
                {"circuito": "Interlagos", "pais": "Brasil", "fim": "10/12/2026"}
            ],
        }
        novo = {
            "temporada": 2026,
            "categoria": "Teste",
            "etapas": [
                {"circuito": "Austin", "pais": "Estados Unidos", "fim": "01/11/2026"}
            ],
        }
        with self.assertRaisesRegex(ValueError, "Interlagos"):
            u.validar_cobertura_etapas_futuras(
                novo, anterior, date(2026, 11, 1), self.identidade
            )

    def test_permite_omissao_de_etapa_que_ja_terminou(self):
        anterior = {
            "temporada": 2026,
            "etapas": [
                {"circuito": "Interlagos", "pais": "Brasil", "fim": "10/10/2026"}
            ],
        }
        novo = {"temporada": 2026, "etapas": []}
        u.validar_cobertura_etapas_futuras(
            novo, anterior, date(2026, 11, 1), self.identidade
        )

    def test_nao_compara_cobertura_entre_temporadas_diferentes(self):
        anterior = {
            "temporada": 2026,
            "etapas": [
                {"circuito": "Interlagos", "pais": "Brasil", "fim": "10/12/2026"}
            ],
        }
        novo = {"temporada": 2027, "etapas": []}
        u.validar_cobertura_etapas_futuras(
            novo, anterior, date(2026, 11, 1), self.identidade
        )


if __name__ == "__main__":
    unittest.main()


class TemporadaEncerradaTest(unittest.TestCase):
    def test_temporada_terminada_somente_apos_o_ultimo_fim(self):
        dados = {
            "temporada": 2026,
            "etapas": [
                {"inicio": "01/03/2026", "fim": "03/03/2026"},
                {"inicio": "01/12/2026", "fim": "05/12/2026"},
            ],
        }
        self.assertTrue(u.temporada_encerrada(dados, date(2026, 12, 6)))
        self.assertFalse(u.temporada_encerrada(dados, date(2026, 12, 5)))

    def test_nao_avanca_com_calendario_incompleto_ou_data_ausente(self):
        self.assertFalse(u.temporada_encerrada({"etapas": []}, date(2026, 12, 20)))
        self.assertFalse(
            u.temporada_encerrada(
                {"etapas": [{"inicio": "01/03/2026", "fim": ""}]},
                date(2026, 12, 20),
            )
        )
        self.assertFalse(
            u.temporada_encerrada(
                {"etapas": [{"inicio": "01/03/2026", "fim": "01/03/2026"}, None]},
                date(2026, 12, 20),
            )
        )
