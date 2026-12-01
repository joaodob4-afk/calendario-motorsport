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
    def test_horarios_de_nashville_e_chicagoland_nao_se_sobrepoem(self):
        cup = json.loads((ASSETS / "nascar_cup_calendar.json").read_text(encoding="utf-8"))
        nashville = next(e for e in cup["etapas"] if e["nomeEvento"] == "Cracker Barrel 400")
        horarios = {s["nome"]: s["horario"] for s in nashville["sessoes"]}
        self.assertEqual(horarios["Practice"], "17:30")
        self.assertEqual(horarios["Qualifying (Impound)"], "18:40")

        xfinity = json.loads((ASSETS / "nascar_xfinity_calendar.json").read_text(encoding="utf-8"))
        chicagoland = next(e for e in xfinity["etapas"] if e["nomeEvento"] == "Cuervo 300")
        self.assertEqual(
            [(s["nome"], s["data"], s["horario"]) for s in chicagoland["sessoes"]],
            [
                ("Practice", "04/07/2026", "14:30"),
                ("Corrida", "04/07/2026", "18:30"),
            ],
        )

    def test_calendarios_nascar_incluem_etapas_e_sessoes(self):
        for arquivo, categoria in CALENDARIOS.items():
            with self.subTest(categoria=categoria):
                caminho = ASSETS / arquivo
                self.assertTrue(caminho.is_file(), f"Arquivo ausente: {arquivo}")
                dados = json.loads(caminho.read_text(encoding="utf-8"))
                self.assertEqual(dados.get("categoria"), categoria)
                self.assertEqual(dados.get("temporada"), 2026)
                etapas = dados.get("etapas", [])
                self.assertGreater(len(etapas), 0, f"{categoria} sem etapas")
                self.assertTrue(
                    all(etapa.get("sessoes") for etapa in etapas),
                    f"{categoria} tem etapa sem sessão"
                )
                for etapa in etapas:
                    horarios = [
                        (sessao["data"], sessao["horario"])
                        for sessao in etapa.get("sessoes", [])
                        if sessao.get("horario") not in ("", "A confirmar", "TBC", "TBA")
                    ]
                    self.assertEqual(
                        len(horarios), len(set(horarios)),
                        f"{categoria}, etapa {etapa.get('etapa')}: sessões com horário duplicado"
                    )


if __name__ == "__main__":
    unittest.main()
