"""Compara fontes de calendário e sessões da F1 sem alterar os dados do app."""
import json, sys, urllib.error, urllib.parse, urllib.request
from collections import Counter
from datetime import datetime, timezone
from pathlib import Path

JOLPICA="https://api.jolpi.ca"
OPENF1="https://api.openf1.org/v1"
HEADERS={"User-Agent":"CalendarioMotorsport-Diagnostic/1.0","Accept":"application/json"}
OUT=Path("diagnostico_f1_apis.json")
ERGAST_FIELDS=("FirstPractice","SecondPractice","ThirdPractice","Qualifying","Sprint","SprintQualifying")

def consultar(url):
    req=urllib.request.Request(url,headers=HEADERS)
    try:
        with urllib.request.urlopen(req,timeout=30) as r:
            raw=r.read().decode("utf-8")
            try: data=json.loads(raw)
            except json.JSONDecodeError: return {"status":r.status,"ok":False,"erro":"Resposta não é JSON","bytes":len(raw)}
            return {"status":r.status,"ok":True,"bytes":len(raw),"dados":data}
    except urllib.error.HTTPError as e:
        return {"status":e.code,"ok":False,"erro":e.read().decode("utf-8",errors="replace")[:1000]}
    except Exception as e:
        return {"status":None,"ok":False,"erro":f"{type(e).__name__}: {e}"}

def lista(data):
    if isinstance(data,list): return data
    if isinstance(data,dict):
        for k in ("data","results","items"):
            if isinstance(data.get(k),list): return data[k]
    return []

def resumir(nome,r,ano):
    s={"fonte":nome,"ano":ano,"http":r.get("status"),"ok":r.get("ok",False)}
    if not r.get("ok"):
        s["erro"]=r.get("erro","Falha sem detalhe"); return s
    d=r.get("dados"); s["bytes"]=r.get("bytes")
    if nome=="Jolpica Alpha schedule":
        root=d.get("data",{}) if isinstance(d,dict) else {}
        events=root.get("events",[]) if isinstance(root,dict) else []
        codes=Counter(); with_schedule=0; race_times=0; samples=[]
        for ev in events if isinstance(events,list) else []:
            agenda=ev.get("schedule") or []
            if agenda: with_schedule+=1
            for item in agenda if isinstance(agenda,list) else []:
                if isinstance(item,dict):
                    code=str(item.get("code") or "SEM_CODIGO"); codes[code]+=1
                    if code.upper()=="R" and item.get("timestamp"): race_times+=1
            if len(samples)<3: samples.append({"round":(ev.get("round") or {}).get("number"),"name":(ev.get("round") or {}).get("name"),"schedule":agenda})
        s.update(temporada_api=root.get("year"),etapas=len(events),etapas_com_sessoes=with_schedule,horarios_corrida=race_times,sessoes_por_codigo=dict(codes),amostras=samples)
    elif nome.startswith("Jolpica Ergast"):
        mr=d.get("MRData",{}) if isinstance(d,dict) else {}
        races=mr.get("RaceTable",{}).get("Races",[]); counts=Counter(); stages=0
        for race in races:
            fields=[f for f in ERGAST_FIELDS if isinstance(race.get(f),dict)]
            if fields: stages+=1; counts.update(fields)
        s.update(temporada_api=mr.get("RaceTable",{}).get("season"),etapas=len(races),etapas_com_sessoes=stages,sessoes_por_campo=dict(counts),amostras=races[:3])
    elif nome=="Jolpica Core seasons":
        items=lista(d); found=[x for x in items if str(x.get("year") or x.get("season") or "")==str(ano)]
        s.update(registros=len(items),temporada_encontrada=bool(found),amostras=found[:3])
    elif nome=="Jolpica Core sessions":
        items=lista(d); types=Counter(str(x.get("type") or x.get("name") or x.get("session") or "SEM_TIPO") for x in items if isinstance(x,dict))
        dates=sum(bool(x.get("date") or x.get("date_start") or x.get("timestamp")) for x in items if isinstance(x,dict))
        s.update(sessoes=len(items),sessoes_com_data=dates,tipos=dict(types),amostras=items[:5])
    elif nome.startswith("OpenF1"):
        items=lista(d); names=Counter(str(x.get("session_name") or x.get("meeting_name") or "SEM_NOME") for x in items if isinstance(x,dict))
        dates=sum(bool(x.get("date_start")) for x in items if isinstance(x,dict))
        s.update(registros=len(items),registros_com_data=dates,nomes=dict(names),gp=sum("grand prix" in str(x.get("meeting_name") or "").lower() for x in items),testes=sum("testing" in str(x.get("meeting_name") or "").lower() for x in items),amostras=items[:5])
    return s

def urls(ano):
    limit=urllib.parse.urlencode({"limit":100})
    return [
      ("Jolpica Alpha schedule",f"{JOLPICA}/f1/alpha/schedules/{ano}/"),
      ("Jolpica Ergast races",f"{JOLPICA}/ergast/f1/{ano}/races/?{limit}"),
      ("Jolpica Ergast JSON",f"{JOLPICA}/ergast/f1/{ano}.json?{limit}"),
      ("Jolpica Core seasons",f"{JOLPICA}/f1/alpha/core/seasons/"),
      ("Jolpica Core sessions",f"{JOLPICA}/f1/alpha/core/sessions/?{urllib.parse.urlencode({'year':ano,'limit':100})}"),
      ("OpenF1 meetings",f"{OPENF1}/meetings?year={ano}"),
      ("OpenF1 sessions",f"{OPENF1}/sessions?year={ano}"),
    ]

def executar(anos):
    report={"gerado_em_utc":datetime.now(timezone.utc).isoformat(),"temporadas":{}}
    for ano in anos:
        print(f"\n===== F1 {ano} ====="); results=[]; responses={}
        for name,url in urls(ano):
            response=consultar(url); responses[name]=response
            summary=resumir(name,response,ano); summary["url"]=url
            results.append({"resumo":summary,"resposta":response})
            print(json.dumps(summary,ensure_ascii=False,separators=(",",":")))
        # Cruza OpenF1 meetings e sessions para exibir a programação de cada GP.
        meetings=responses.get("OpenF1 meetings",{}).get("dados",[])
        sessions=responses.get("OpenF1 sessions",{}).get("dados",[])
        if isinstance(meetings,list) and isinstance(sessions,list):
            by_meeting={}
            for session in sessions:
                if isinstance(session,dict):
                    by_meeting.setdefault(session.get("meeting_key"),[]).append(session)
            por_etapa=[]
            for meeting in meetings:
                if not isinstance(meeting,dict): continue
                items=sorted(by_meeting.get(meeting.get("meeting_key"),[]),key=lambda x:x.get("date_start") or "")
                por_etapa.append({
                    "meeting":meeting.get("meeting_name"),
                    "local":meeting.get("location"),
                    "circuito":meeting.get("circuit_short_name"),
                    "inicio":meeting.get("date_start"),
                    "fim":meeting.get("date_end"),
                    "cancelado":meeting.get("is_cancelled"),
                    "sessoes":[{"nome":x.get("session_name"),"tipo":x.get("session_type"),"inicio":x.get("date_start"),"fim":x.get("date_end")} for x in items],
                })
            for item in results:
                if item["resumo"]["fonte"]=="OpenF1 sessions":
                    item["resumo"]["por_etapa"]=por_etapa
                    item["resumo"]["etapas_com_sessoes"]=sum(bool(x["sessoes"]) for x in por_etapa)
        report["temporadas"][str(ano)]=results
    OUT.write_text(json.dumps(report,ensure_ascii=False,indent=2),encoding="utf-8")
    print(f"\nRelatório salvo: {OUT}"); print("Somente leitura: nenhum calendário do app foi alterado.")
    return 0

if __name__=="__main__":
    target=int(sys.argv[1]) if len(sys.argv)>1 else 2027
    control=int(sys.argv[2]) if len(sys.argv)>2 else target-1
    sys.exit(executar(sorted({control,target})))
