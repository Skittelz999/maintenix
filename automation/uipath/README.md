# UiPath och Maintenix lokalt

Starta PostgreSQL med `docker compose up -d` från roten. Starta om backend från backend-katalogen med `.\mvnw.cmd spring-boot:run`. Flyway kör V5 vid start. Använd en lokal demodatabas med ett administratörskonto enligt projektets [startguide](../../README.md). Kontrollera GET http://localhost:8080/actuator/health som ska ge 200 och `{"status":"UP"}`.

Använd HTTP Request i Studio eller en REST-klient. Alla sökvägar nedan utgår från `http://localhost:8080/api`. Skicka JSON med Content-Type application/json. Ersätt platshållare i minnet. Alla anrop utom login kräver `Authorization: Bearer <accessToken>`. GET saknar body. Spara inga lösenord, tokens eller råa anrop i projekt eller loggar.

Öppna `Maintenix.Intake/project.json` i UiPath Studio för Windows. Kopiera `config.example.json` till `config.local.json` i den här katalogen. Ange API-adress, automationEmail och lokala UUID:n. Credential Asset MaintenixDemo är namngivet i Authenticate.xaml och dess användarnamn ersätter det konfigurerade värdet. Kör Main efter förberedelserna. Behåll IntakeTemplate.xlsx i projektroten. Konfiguration, lokala skript och Output ska stanna utanför Git.

## 1. Förbered som administratör

POST `/auth/login` med administratörens uppgifter hämtar en token.

```json
{"email":"<adminens e-post>","password":"<från säker lagring>"}
```

200 ger `{"accessToken":"<JWT>","tokenType":"Bearer"}`. Använd denna token endast för förberedelser. POST `/users` en gång med följande kropp.

```json
{"email":"robot@example.invalid","password":"<från säker lagring>","firstName":"Demo","lastName":"Robot","role":"AUTOMATION"}
```

Välj ett separat lösenord (8–72 tecken, högst 72 UTF-8-byte för BCrypt). Lägg e-post och lösenord i ett Credential Asset med namnet MaintenixDemo i robotens Orchestrator-mapp. 201 ger följande struktur. Befintlig adress ger 409 och ändrar inte kontot.

```json
{"id":"<UUID>","email":"robot@example.invalid","firstName":"Demo","lastName":"Robot","role":"AUTOMATION","active":true,"createdAt":"<ISO-8601>","updatedAt":"<ISO-8601>"}
```

Skapa vid behov två fiktiva fastigheter och en tekniker via adminvyn. Alternativt använd POST `/properties` med `{"name":"Demoskolan","addressLine":"Testgatan 1","postalCode":"12345","city":"Demostad"}` och upprepa för Demobiblioteket. 201 ger ett fastighetsobjekt enligt nedan. För tekniker används samma användarkontrakt med annan e-post, eget lösenord och rollen TECHNICIAN. GET `/users?role=TECHNICIAN&active=true` ger 200 och en array av användarobjekt enligt ovan. Kopiera teknikerns id till varje routes-post i en lokal kopia av [konfigurationen](config.example.json). Samma tekniker kan användas för alla kategorier.

## 2. Logga in som robot

Hämta uppgifterna med Get Credential och gör POST `/auth/login` igen med `{"email":"robot@example.invalid","password":"<lösenord från asset>"}`. Använd accessToken från 200-svaret för resten av körningen. Markera känsliga aktiviteter som privata. Vid 401 eller 403 under ärendebearbetningen stoppar roboten fortsatta API-anrop. Kontrollera behörigheten innan en ny körning.

GET `/properties` ger 200 och en array med aktiva fastigheter. GET `/properties/{id}` ger ett objekt, 403 för inaktiv fastighet eller 404 om id saknas.

```json
[{"id":"<UUID>","name":"Demoskolan","addressLine":"Testgatan 1","postalCode":"12345","city":"Demostad","active":true,"createdAt":"<ISO-8601>","updatedAt":"<ISO-8601>"}]
```

Fyll i properties.SCH och properties.LIB med respektive UUID. Kontrollera vid varje körning att båda finns i listan. Roboten saknar åtkomst till användarregistret.

## 3. Behandla anmälningar

Läs [rapportfilen](data/reports.example.json) som en array i filordning. Slå upp propertyKey i properties och category i routes. Stoppa raden vid okänd nyckel, saknad referens, tom titel eller tom beskrivning. Titel får ha högst 200 tecken. Mappa prioritet från routes och skicka endast följande fält till POST `/work-orders`.

```json
{"externalReference":"DEMO-001","propertyId":"<skolans UUID>","title":"Läckande rör","description":"Vatten droppar i matsalen","priority":"URGENT"}
```

201 innebär skapad och 200 innebär samma order vid omkörning. Båda ger aktuell order enligt följande exempel.

```json
{"id":"<order-UUID>","propertyId":"<skolans UUID>","propertyName":"Demoskolan","createdByUserId":"<robot-UUID>","createdByName":"Demo Robot","assignedToUserId":null,"title":"Läckande rör","description":"Vatten droppar i matsalen","priority":"URGENT","status":"NEW","externalReference":"DEMO-001","createdAt":"<ISO-8601>","updatedAt":"<ISO-8601>"}
```

GET `/work-orders` ger 200 med en array av egna order. GET `/work-orders/{id}` ger 200 med ett eget objekt. Annan skapares objekt ger 403.

Referensen trimmas, är skiftlägeskänslig och har högst 128 tecken. Behåll samma konto och referens vid omkörning. Ändrad titel, beskrivning, giltig aktiv fastighet eller prioritet ger 409 för använd referens. Prioritet får vara LOW, MEDIUM, HIGH eller URGENT. Utelämnad prioritet motsvarar MEDIUM. Befintliga klienter kan utelämna referens och då skapas en ny order per POST.

## 4. Tilldela och hantera avvikelser

Endast om status är NEW och assignedToUserId är null, gör PATCH `/work-orders/{id}/assign` med `{"technicianId":"<UUID från routes>"}`. 200 ger orderobjektet med ASSIGNED och teknikerns UUID i assignedToUserId. Roboten registrerar misslyckad tilldelning som ett tekniskt fel. Vid manuell felsökning efter timeout eller 409, läs om ordern. Behåll befintlig tilldelning. Markera redan rätt tilldelning som klar och avvikande tilldelning för manuell kontroll. Vid timeout på POST kan samma kropp skickas igen. Begränsa återförsök vid nätfel och 5xx.

| HTTP | Åtgärd |
|---|---|
| 400 | Kontrollera JSON, obligatoriska fält, UUID, prioritet och aktiv tekniker. |
| 401 | Kontrollera inloggningen eller förnya JWT. |
| 403 | Kontrollera behörighet, ägarskap och aktiv fastighet. |
| 404 | Kontrollera fastighets-, order- eller tekniker-ID. |
| 409 | Vid skapande, granska ändrade uppgifter. Vid tilldelning, läs om ordern. |

Exempel på felsvar för ändrat underlag följer här.

```json
{"timestamp":"<ISO-8601>","status":409,"error":"Conflict","message":"Reference already used with different creation data","path":"/api/work-orders"}
```

Logga endast utfall och tekniska ID:n. Se [acceptanstestet](../../docs/automation-mvp.md) för förväntat antal per körning.
