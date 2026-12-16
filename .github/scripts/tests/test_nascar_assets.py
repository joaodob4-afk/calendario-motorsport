import json
import unittest
from pathlib import Path


ROOT = Path(__file__).resolve().parents[3]
ASSETS = ROOT / "app" / "src" / "main" / "assets"

CALENDARIOS = {
    "nascar_cup_calendar.json": "NASCAR Cup Series",
    "nascar_xfinity_calendar.json": "NASCAR O'Reilly Auto Parts Series",
    "nascar_truck_calendar.json": "NASCAR Craftsman Truck Series",
}


class NascarAssetsTest(unittest.TestCase):
    def test_calendarios_nascar_2027_nao_publicam_etapas_sem_sessoes(self):
        for arquivo, categoria in CALENDARIOS.items():
            with self.subTest(categoria=categoria):
                caminho = ASSETS / arquivo
                self.assertTrue(caminho.is_file(), f"Arquivo ausente: {arquivo}")
                dados = json.loads(caminho.read_text(encoding="utf-8"))
                self.assertEqual(dados.get("categoria"), categoria)
                self.assertEqual(dados.get("temporada"), 2027)
                etapas = dados.get("etapas", [])
                self.assertIsInstance(etapas, list)
                self.assertTrue(
                    all(isinstance(etapa.get("sessoes"), list) for etapa in etapas),
                    f"{categoria} contém uma lista de sessões inválida",
                )
                self.assertTrue(
                    all(etapa["sessoes"] for etapa in etapas),
                    f"{categoria} contém etapa sem sessões confirmadas",
                )
                self.assertTrue(
                    all(
                        not sessao.get("provisorio")
                        for etapa in etapas
                        for sessao in etapa["sessoes"]
                    ),
                    f"{categoria} contém horários provisórios no calendário publicado",
                )


if __name__ == "__main__":
    unittest.main()
