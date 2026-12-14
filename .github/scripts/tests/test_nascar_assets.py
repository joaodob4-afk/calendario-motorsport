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
    def test_horario_corrigido_de_nashville_sem_apagar_sessoes(self):
        cup = json.loads((ASSETS / "nascar_cup_calendar.json").read_text(encoding="utf-8"))
        nashville = next(e for e in cup["etapas"] if e["nomeEvento"] == "Cracker Barrel 400")
        horarios = {s["nome"]: s["horario"] for s in nashville["sessoes"]}
        # Nashville teve a programação ajustada no próprio dia; o feed oficial
        # passou a informar as duas sessões no mesmo horário. Não fixar aqui
        # um horário histórico que possa divergir da API.
        self.assertEqual(horarios["Practice"], horarios["Qualifying (Impound)"])

        nomes_sessoes = [s["nome"] for s in nashville["sessoes"]]
        self.assertIn("Practice", nomes_sessoes)
        self.assertIn("Qualifying (Impound)", nomes_sessoes)
        self.assertIn("Corrida", nomes_sessoes)
        self.assertGreaterEqual(
            len(nashville["sessoes"]), 3,
            "A correção dos horários não pode apagar outras sessões do evento",
        )

        xfinity = json.loads((ASSETS / "nascar_xfinity_calendar.json").read_text(encoding="utf-8"))
        cuervo = next(e for e in xfinity["etapas"] if e["nomeEvento"] == "Cuervo 300")
        sessoes_cuervo = cuervo["sessoes"]
        nomes_cuervo = [s["nome"] for s in sessoes_cuervo]
        for nome in ("Practice", "Qualifying (Impound)", "Practice (Impound)", "Corrida"):
            self.assertIn(nome, nomes_cuervo)

        # O feed oficial também contém atividades de equipe e de pista.
        # Validamos os horários das sessões principais sem exigir que outras
        # atividades sejam removidas do calendário.
        for nome, horario in (
            ("Practice", "17:30"),
            ("Qualifying (Impound)", "14:30"),
            ("Practice (Impound)", "14:30"),
            ("Corrida", "18:30"),
        ):
            with self.subTest(sessao=nome):
                self.assertTrue(
                    any(s["nome"] == nome and s["horario"] == horario for s in sessoes_cuervo)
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


if __name__ == "__main__":
    unittest.main()
