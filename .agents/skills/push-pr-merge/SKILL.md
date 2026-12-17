---
name: push-pr-merge
description: Schließt eine Änderung im Tara-Browser-Projekt ab – prüfen, ob alles sauber umgesetzt ist, committen, pushen, PR erstellen, standardmäßig ein CodeRabbit-Review einholen und Feedback umsetzen, und selbst mergen, wenn alles passt. Verwenden, wenn der Nutzer die Arbeit abschließen will (z. B. „prüfen, ob alles sauber umgesetzt ist“, „push und PR“, „CodeRabbit-Review“, „merge, wenn alles passt“). Ein CodeRabbit-Review wird nur bei wirklich winzigen, rein optischen Änderungen übersprungen.
---

# Push, PR, CodeRabbit-Review, Merge

Übernimm die Arbeit aus dem aktuellen Chat bis zum gemergten PR, ohne für Push, PR, Review oder Merge noch einmal nachzufragen. Der Nutzer hat diesen Ablauf am Ende eines Tasks bereits autorisiert.

## Ablauf

1. **Sauberkeit prüfen.** Lies die Änderung im aktuellen Chat vollständig gegen den aktuellen Stand des Zielbranches (inklusive uncommitteter Dateien). Prüfe, ob die Anforderung vollständig und ohne Fehler, Reste oder versehentliche Änderungen umgesetzt ist. Führe die passenden Tests, Builds oder Checks für die betroffenen Bereiche aus. Behebe gefundene Probleme und prüfe danach erneut.
2. **Committen und pushen.** Committe nur die Änderungen dieses Tasks und pushe den Branch. War noch kein Feature-Branch vorhanden, lege einen an. Öffne einen PR gegen den Standardbranch oder nutze den bereits offenen PR. Beschreibe im PR kurz, was geändert wurde und welche Checks gelaufen sind.
3. **CodeRabbit-Review: standardmäßig immer, nur bei Winzigkeiten nicht.**
   - **Im Normalfall (ca. 90 %): CodeRabbit-Review machen.** Jede Änderung, die mehr als ein paar rein optische Zeilen ist – also Logik, Verhalten, Daten, Build, Tests oder einfach nicht ganz winzig – bekommt ein CodeRabbit-Review für den aktuellen PR-Stand. Im Zweifel immer Review.
   - **Nur ausnahmsweise überspringen:** wirklich winzig – nur ein paar Zeilen und ausschließlich Aussehen, Text oder Styling, ohne Logik-, Verhaltens-, Daten- oder Build-Änderung.
   - Fragt der Nutzer ausdrücklich nach einem Review, immer machen.
4. **Review abarbeiten.** Prüfe die CodeRabbit-Kommentare inhaltlich. Setze berechtigte Punkte um, committe und pushe die Korrekturen. Lass den neuen Stand erneut von CodeRabbit prüfen. Wiederhole das, bis keine offenen berechtigten Punkte mehr da sind. Bei einem Rate-Limit warte auf den nächsten verfügbaren Review-Termin und fordere ihn dann erneut an; merge in diesem Fall nicht ungeprüft.
5. **Mergen, wenn alles passt.** Merge den PR selbst, sobald der aktuelle Stand vollständig geprüft ist, alle nötigen Checks grün sind und keine offenen Punkte mehr bestehen. Nutze die übliche Merge-Methode des Projekts und umgehe keine Checks.
6. **Kurz berichten.** Nenne PR-Link, ob und was CodeRabbit gefunden hat, welche Checks gelaufen sind und ob gemergt wurde. Wenn etwas blockiert ist, sage klar warum und was noch fehlt.
