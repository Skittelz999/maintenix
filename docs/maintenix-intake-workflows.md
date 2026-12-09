# Maintenix Intake i UiPath Studio

Processen använder Windows och Visual Basic. Öppna [projektet](../automation/uipath/Maintenix.Intake/project.json) och följ [körguiden](../automation/uipath/README.md).

| Workflow | Ansvar |
|---|---|
| Main | Orkestrerar körningen och skapar en ny DataRow per anmälan |
| Initialize | Läser lokal konfiguration och API-adress |
| Authenticate | Hämtar MaintenixDemo från Orchestrator och loggar in |
| GetProperties | Hämtar aktiva fastigheter |
| LoadReports | Läser JSON-arrayen i filordning |
| ProcessReport | Validerar fält och väljer fastighet, prioritet och tekniker |
| CreateWorkOrder | Skapar eller återanvänder arbetsorder och registrerar konflikter |
| AssignTechnician | Kontrollerar status och befintlig tilldelning före PATCH |
| GenerateReport | Kopierar Excel-mallen och fyller tre blad |

Main skapar en DataTable och en ny DataRow per rapport. ProcessReport, CreateWorkOrder och AssignTechnician tar emot samma rad via `in_result` (In, System.Data.DataRow). Anropen måste köras utan isolering för att dela radens ändringar. GenerateReport tar emot `in_dt_results` (In, System.Data.DataTable). Lägg IntakeTemplate.xlsx i projektroten. Output/Intake_*.xlsx skapas med UTC-tid. En rapport är färdig först när loggen bekräftar att den sparats.

Kontrollera i Studio med Validate Project och Run Main. Results ska ha 14 poster från rad 4. Summary ska visa 14, 0, 11, 0, 11, 2, 1, 0 i ordning. Exceptions ska ha två Invalid och en Conflict. Kontrollera att ytterligare en körning ger en separat fil. Prova timeout och misslyckad PATCH i en isolerad testmiljö. Kontrollera att endast en rad skrivs per ärende och att PATCH inte upprepas. HTTP 401/403 stoppar vidare API-anrop och markerar återstående rader som tekniska fel före rapportering och avbruten körning. Initieringsfel avbryter före rapportsteget.

Efter kvalitetsgranskningen gav UiPath Studio CommandLine analyze exitkod 1. Antalet fel låg kvar på 1, varningarna minskade från 45 till 1 och informationsposterna låg kvar på 10. ST-NMG-002, ST-NMG-004, ST-NMG-009, ST-NMG-011 och ST-USG-020 har nu noll träffar. Workflow-argument följer in_ och out_. Tabellerna heter dt_results, dt_summary och dt_exceptions. De tre nya loggarna anger att konfigurationen lästs, att autentiseringsflödet slutförts och hur många ärenden som lästs in.

**ST-USG-034 (varning).** Maintenix är ett självständigt portfolioprojekt utan Automation Hub-post. URL-fältet lämnas därför tomt.

**ST-SEC-009 (fel).** LoginRequest.java kräver password som en icke-tom String. Authenticate.xaml skickar JSON via NetHttpRequest.TextPayload. Aktivitetens SecureString-stöd för andra autentiseringsmetoder ersätter inte ett JSON-fält. Den befintliga konverteringen via NetworkCredential ligger kvar synlig i Authenticate.xaml. Att flytta den till Invoke Code skulle inte minska exponeringen. Regeln är aktiv.
