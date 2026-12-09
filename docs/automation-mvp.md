# Maintenix Municipal Automation – etapp 1

En fiktiv felanmälan blir en arbetsorder via REST. Följ [körguiden](../automation/uipath/README.md) för konto, kontrakt och testdata. UiPath-processen körs från Main.xaml i Studio. Kategorier och prioriteringar är demoregler.

## Acceptanstest

1. Kör från backend med Docker igång och Java 21 eller kompatibel JDK. Kör `.\mvnw.cmd test` för hela sviten eller `.\mvnw.cmd "-Dtest=WorkOrderAutomationIntegrationTests" test` för robotfallen. Testcontainers använder separata databaser. Kör `npm.cmd run build` från frontend med installerade beroenden.
2. Följ körguiden med ett nytt demokonto och behandla 14 rader i filordning. Tio ska skapas, två stoppas lokalt, en ge 200 och en ge 409. Vid omkörning väntas elva 200, två lokala avvikelser och en 409. Antalet order förblir tio.
3. Tilldela en order manuellt som admin före robotens PATCH. Kontrollera 409 och oförändrad tekniker. Starta arbetet som teknikern. Skicka samma POST igen och kontrollera samma id och IN_PROGRESS.
4. Kontrollera att roboten får 403 för användarlistan, en annan skapares order och statusändringar. Visa resultatet i den befintliga adminvyn.

## Tekniska val

Flyway V5 bevarar äldre rader med NULL i båda nya fälten. Referensen är unik per skaparkonto. Vid referens låses kontoraden fram till commit före uppslag och eventuell insert. PostgreSQLs READ COMMITTED låter nästa anrop se resultatet. Detta serialiserar även olika referenser från samma konto, en avvägning för små demovolymer.

SHA-256 beräknas på längdprefixade UTF-8-fält i ordningen fastighets-UUID, titel, beskrivning och effektiv prioritet. Fingeravtrycket sparas vid skapande. Tilldelning och status ingår inte. Befintlig versionskontroll skyddar samtidiga ändringar. Händelser för skapande med referens, omkörning, referenskonflikt och tilldelning loggar order-ID utan nyttolast. Referenser ska vara opersonliga ärendenummer.

Robotkontot är avsett för API:t. Webbklienten har kvar sina tre interaktiva roller. Inga externa e-tjänster eller register krävs.
