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
    def test_calendarios_nascar_2027_mantem_etapas_sem_horarios_nao_confirmados(self):
        for arquivo, categoria in CALENDARIOS.items():
            with self.subTest(categoria=categoria):
                caminho = ASSETS / arquivo
                self.assertTrue(caminho.is_file(), f"Arquivo ausente: {arquivo}")
                dados = json.loads(caminho.read_text(encoding="utf-8"))
                self.assertEqual(dados.get("categoria"), categoria)
                self.assertEqual(dados.get("temporada"), 2027)
                etapas = dados.get("etapas", [])
                self.assertGreater(len(etapas), 0, f"{categoria} sem etapas")
                self.assertTrue(
                    all(isinstance(etapa.get("sessoes"), list) for etapa in etapas),
                    f"{categoria} contém uma lista de sessões inválida",
                )
                self.assertTrue(
                    any(not etapa["sessoes"] for etapa in etapas),
                    f"{categoria} deveria manter etapas oficiais ainda sem sessões",
                )
                self.assertTrue(
                    all(
                        not sessao.get("provisorio")
                        for etapa in etapas
                        for sessao in etapa["sessoes"]
                    ),
                    f"{categoria} contém horários provisórios no calendário publicado",
                )

    def test_nashville_2027_permanece_no_calendario_cup(self):
        cup = json.loads((ASSETS / "nascar_cup_calendar.json").read_text(encoding="utf-8"))
        nashville = next(
            etapa for etapa in cup["etapas"]
            if etapa["circuito"] == "Nashville Superspeedway"
        )
        self.assertEqual(nashville["inicio"], "06/06/2027")
        self.assertIsInstance(nashville["sessoes"], list)


if __name__ == "__main__":
    unittest.main()
