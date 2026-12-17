import importlib.util
import unittest
from pathlib import Path

PATH=Path(__file__).resolve().parents[1]/"diagnostico_f1_apis.py"
SPEC=importlib.util.spec_from_file_location("diagnostico_f1_apis",PATH)
MOD=importlib.util.module_from_spec(SPEC); SPEC.loader.exec_module(MOD)

class DiagnosticoF1ApisTests(unittest.TestCase):
    def test_alpha_conta_etapas_e_codigos(self):
        response={"ok":True,"status":200,"bytes":123,"dados":{"data":{"year":2027,"events":[
          {"round":{"number":1,"name":"GP 1"},"schedule":[{"code":"FP1","timestamp":"2027-03-01T10:00:00Z"},{"code":"R","timestamp":"2027-03-03T10:00:00Z"}]},
          {"round":{"number":2,"name":"GP 2"},"schedule":[]}]}}}
        result=MOD.resumir("Jolpica Alpha schedule",response,2027)
        self.assertEqual(result["etapas"],2); self.assertEqual(result["etapas_com_sessoes"],1)
        self.assertEqual(result["horarios_corrida"],1); self.assertEqual(result["sessoes_por_codigo"],{"FP1":1,"R":1})
    def test_ergast_conta_campos_de_sessao(self):
        response={"ok":True,"status":200,"bytes":123,"dados":{"MRData":{"RaceTable":{"season":"2027","Races":[
          {"FirstPractice":{"date":"2027-03-01"},"Qualifying":{"date":"2027-03-02"}},{"date":"2027-03-09"}]}}}}
        result=MOD.resumir("Jolpica Ergast races",response,2027)
        self.assertEqual(result["etapas"],2); self.assertEqual(result["etapas_com_sessoes"],1)
        self.assertEqual(result["sessoes_por_campo"],{"FirstPractice":1,"Qualifying":1})
    def test_falha_de_fonte_nao_interrompe_resumo(self):
        result=MOD.resumir("OpenF1 sessions",{"ok":False,"status":404,"erro":"not found"},2027)
        self.assertFalse(result["ok"]); self.assertEqual(result["http"],404)
    def test_consulta_sete_endpoints_por_temporada(self):
        sources=MOD.urls(2027); names=[name for name,_ in sources]
        self.assertEqual(len(sources),7); self.assertIn("Jolpica Alpha schedule",names)
        self.assertIn("Jolpica Ergast races",names); self.assertIn("OpenF1 sessions",names)

if __name__=="__main__": unittest.main()
