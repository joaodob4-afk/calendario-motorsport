"""Datas de etapas publicadas oficialmente pela FIA quando as páginas detalhadas ainda não existem.

Fonte: https://www.fia.com/news/fia-formula-2-and-formula-3-championships-announce-2027-calendars
As datas representam o intervalo do evento, não horários de sessões.
"""

CALENDARIOS = {
    2027: {
        "F2": [
            ("sakhir", "2027-03-12", "2027-03-14"),
            ("jeddah", "2027-03-19", "2027-03-21"),
            ("melbourne", "2027-04-02", "2027-04-04"),
            ("montreal", "2027-05-20", "2027-05-23"),
            ("monte-carlo", "2027-06-03", "2027-06-06"),
            ("silverstone", "2027-07-02", "2027-07-04"),
            ("spielberg", "2027-07-09", "2027-07-11"),
            ("monza", "2027-09-03", "2027-09-05"),
            ("madrid", "2027-09-10", "2027-09-12"),
            ("baku", "2027-09-24", "2027-09-26"),
            ("istanbul", "2027-10-01", "2027-10-03"),
            ("mexico-city", "2027-10-29", "2027-10-31"),
            ("lusail", "2027-12-03", "2027-12-05"),
            ("yas-marina", "2027-12-10", "2027-12-12"),
        ],
        "F3": [
            ("sakhir", "2027-03-12", "2027-03-14"),
            ("jeddah", "2027-03-19", "2027-03-21"),
            ("melbourne", "2027-04-02", "2027-04-04"),
            ("montreal", "2027-05-20", "2027-05-23"),
            ("monte-carlo", "2027-06-03", "2027-06-06"),
            ("silverstone", "2027-07-02", "2027-07-04"),
            ("spielberg", "2027-07-09", "2027-07-11"),
            ("monza", "2027-09-03", "2027-09-05"),
            ("madrid", "2027-09-10", "2027-09-12"),
            ("istanbul", "2027-10-01", "2027-10-03"),
        ],
    }
}


def calendario_oficial(categoria, temporada):
    """Retorna cópia dos intervalos oficiais conhecidos para a temporada."""
    itens = CALENDARIOS.get(int(temporada), {}).get(str(categoria).upper(), [])
    return [
        {"slug": slug, "inicio": inicio, "fim": fim}
        for slug, inicio, fim in itens
    ]


def intervalo_oficial(categoria, temporada, slug):
    """Retorna (início, fim) de uma etapa, ou None quando não há fonte oficial."""
    for etapa in calendario_oficial(categoria, temporada):
        if etapa["slug"] == slug:
            return etapa["inicio"], etapa["fim"]
    return None
