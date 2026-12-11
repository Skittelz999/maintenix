# Maintenix Municipal Automation

[![CI](https://github.com/Skittelz999/maintenix/actions/workflows/ci.yml/badge.svg?branch=main)](https://github.com/Skittelz999/maintenix/actions/workflows/ci.yml)

Maintenix samlar fastigheter och arbetsorder i ett webbaserat gränssnitt. Backend är byggd med Spring Boot och PostgreSQL; frontend med React och Vite.

## Kommunal felanmälan med UiPath

Maintenix Intake omvandlar JSON-felanmälningar till arbetsorder. UiPath-processen är färdig och har verifierats genom upprepade körningar i Studio. FME-integrationen är planerad för nästa etapp och är ännu inte implementerad.

```mermaid
flowchart LR
  JSON[Felanmälningar] --> Robot[UiPath Intake]
  Asset[Orchestrator Credential Asset] --> Robot
  Robot -->|REST och JWT| API[Spring Boot]
  Web[React] --> API
  API --> DB[(PostgreSQL)]
  Robot --> Excel[Excel-rapport]
```

[Main.xaml](automation/uipath/Maintenix.Intake/Main.xaml) läser konfigurationen, autentiserar roboten och hämtar aktiva fastigheter. Varje ärende behandlas separat. Rollen AUTOMATION kan läsa aktiva fastigheter och hantera sina egna arbetsorder. Robotens enda väg till verksamhetsdata är REST-API:t.

1. Referens, fastighetsnyckel, kategori, titel och beskrivning krävs. Titeln får vara högst 200 tecken. Fastigheten måste vara aktiv och kategorin måste ha en konfigurerad prioritet och tekniker.
2. En ny referens ger HTTP 201. Samma skaparkonto, referens och skapandeuppgifter ger HTTP 200 med befintlig order. Ändrade uppgifter för samma referens ger HTTP 409.
3. Roboten tilldelar endast en order med status NEW som saknar tekniker. Ett misslyckat tilldelningsanrop upprepas inte automatiskt.
4. Varje inkommande rad får ett resultat. En tidsstämplad arbetsbok i Output innehåller Summary, Results och Exceptions.

### Verifierade demokörningar

Den första körningen skapade och tilldelade tio unika arbetsorder. Vid omkörning med [samma 14 anmälningar](automation/uipath/data/reports.example.json) verifierades följande utfall i Studio.

| Utfall | Antal |
|---|---:|
| Befintliga arbetsorder, HTTP 200 | 11 |
| Ogiltiga anmälningar | 2 |
| Referenskonflikter, HTTP 409 | 1 |
| Nya arbetsorder | 0 |
| Tekniska fel | 0 |

Alla elva befintliga träffar hoppade över tilldelningen. Ingen tekniker tilldelades på nytt.

Se [körguiden](automation/uipath/README.md), [arbetsflöden och säkerhetsavvikelser](docs/maintenix-intake-workflows.md) samt [API-testerna](docs/automation-mvp.md). Workflow Analyzer har ett kvarstående fel (ST-SEC-009) och en varning (ST-USG-034).

## CI

GitHub Actions kör vid push till `main` och pull requests mot `main`. CI verifierar backendens hela testsvit med Java 21 och Testcontainers, frontendens produktionsbygge med Node.js 24 LTS samt backendens Docker-image. Backendtester och frontendbygge körs parallellt; Docker-bygget startar först när backendtesterna lyckats. När alla tre kontroller lyckats publicerar ett separat jobb backendens image till Amazon ECR, endast vid push till `main` i `Skittelz999/maintenix`. Pull requests får inga AWS-behörigheter. Ingen driftsättning sker. Publiceringen kräver AWS-konfigurationen nedan, men inga GitHub secrets.

## Kör lokalt

1. Starta databasen: `docker compose up -d`.
2. Sätt `BOOTSTRAP_ADMIN_EMAIL` och `BOOTSTRAP_ADMIN_PASSWORD` i terminalen och starta backend från `backend` med `mvn spring-boot:run`. Ett administratörskonto skapas om den angivna e-postadressen saknas, även om andra användare redan finns. Befintliga konton och lösenord ändras aldrig automatiskt.
3. Kör `npm install` och `npm run dev` från `frontend`.
4. Öppna adressen som Vite skriver ut. Logga in som administratör och skapa en fastighet, en hyresgäst och en tekniker. Låt hyresgästen skapa en arbetsorder, tilldela den till teknikern och stäng ärendet efter att teknikern markerat det färdigt.

Mer information om gränssnittet finns i [frontend/README.md](frontend/README.md).

## Backend i produktion

Aktivera `application-prod.properties` med `SPRING_PROFILES_ACTIVE=prod`. Sätt `DB_URL` (en PostgreSQL JDBC-URL), `DB_USERNAME`, `DB_PASSWORD` och `JWT_SECRET` via driftmiljöns hemlighetshantering. Produktionsprofilen har inga reservvärden för dessa variabler. Använd en slumpmässigt genererad JWT-hemlighet med minst 32 byte och samma värde på alla instanser. `PORT` är valfri och har standardvärdet `8080`. Den lokala konfigurationen är oförändrad.

Terminera HTTPS i en betrodd reverse proxy/load balancer och tillåt endast trafik därifrån till backend. Produktionsprofilen använder Tomcats stöd för `X-Forwarded-For` och `X-Forwarded-Proto`; kontrollera proxyernas betrodda adresser och att klientens vidarebefordrade headers hanteras säkert. Se [Spring Boots proxydokumentation](https://docs.spring.io/spring-boot/how-to/webserver.html). Använd TLS med servercertifikatverifiering för databasanslutningen och håll databasen privat. Flyway kör migreringar vid start och Hibernate validerar schemat.

Vid kommande AWS-deployment ska load balancern ha HTTPS på port 443 med ett giltigt certifikat; eventuell publik port 80 ska endast omdirigera till HTTPS. För denna portfolio/demo placeras Fargate-tasks i publika subnet med publik IP för utgående HTTPS, men backendens port 8080 ska endast tillåta trafik från load balancerns security group. Databasen ska ligga i privata subnet med `publicly_accessible = false` och endast tillåta anslutningar från backendens security group på 5432. Applikationens interna HTTP-anslutning och HTTP-health check förutsätter denna nätverksgräns; backendens API ska inte vara direkt åtkomligt från internet.

Behåll `server.forward-headers-strategy=native` och Tomcats filtrering av betrodda proxyadresser. Anpassa vid behov `SERVER_TOMCAT_REMOTEIP_INTERNAL_PROXIES` till deploymentens proxyadresser; sätt aldrig ett tomt värde, eftersom det litar på alla avsändare. Proxy/load balancer ska sätta korrekt `X-Forwarded-Proto` och hantera `X-Forwarded-For` så att klientens egna headers inte betraktas som betrodda. HTTPS-omdirigering sker i load balancern, så interna health checks kan fortsätta använda HTTP.

### PostgreSQL TLS

Använd följande form för `DB_URL` i produktion, med den riktiga RDS-endpointen som värdnamn:

```text
jdbc:postgresql://<rds-endpoint>:5432/maintenix?sslmode=verify-full&sslrootcert=/app/certs/rds-ca-bundle.pem
```

`verify-full` kontrollerar både certifikatkedjan och värdnamnet. `require` krypterar men verifierar inte serverns identitet; standardläget `prefer` kan dessutom falla tillbaka till okrypterat. Hämta aktuell CA-bundle från [AWS RDS-certifikatdokumentationen](https://docs.aws.amazon.com/AmazonRDS/latest/UserGuide/UsingWithRDS.SSL.html) och gör den tillgänglig skrivskyddad på angiven sökväg i containern, läsbar för UID 10001. CA-bundlen är publik; lösenord och privata nycklar ska aldrig byggas in i imagen. För lokal Dockerkörning kan filen bind-mountas med `--mount type=bind,source=<absolut-ca-fil>,target=/app/certs/rds-ca-bundle.pem,readonly`.

Kontrollera också att RDS kräver TLS genom `rds.force_ssl=1`. Det ersätter inte klientens certifikat- och värdnamnsverifiering. Samma JDBC-URL används av Flyway. Innan publik drift ska anslutningen provas med rätt CA och därefter verifieras att fel CA eller värdnamn avvisas. Se [pgJDBC:s SSL-dokumentation](https://jdbc.postgresql.org/documentation/ssl/) och [RDS PostgreSQL TLS](https://docs.aws.amazon.com/AmazonRDS/latest/UserGuide/PostgreSQL.Concepts.General.SSL.html). Lokal utveckling och Testcontainers använder fortsatt sin lokala databas utan TLS; produktions-URL:n behöver därför konfigureras uttryckligen enligt ovan.

### JWT och lokala hemligheter

JWT måste ha applikationens issuer (`maintenix`) och en giltig expiration. Signatur, HS256 och tidsvalidering behålls. Använd en separat slumpmässig `JWT_SECRET` för varje miljö; dela inte nyckeln med andra applikationer. Aktuell användarstatus och roll kontrolleras i databasen för varje autentiserat JWT-anrop.

Git ignorerar `.env`, `.env.*`, `*.env`, lokala `secrets`/`.secrets`/`.aws`-kataloger, privata nyckelfiler, keystores och `application-local.*`. Dockerbyggkontexten utesluter också dessa filer. Ignorering skyddar mot vanlig oavsiktlig incheckning, men stoppar inte `git add -f`, redan spårade filer eller hemligheter inskrivna i vanlig källkod. Granska därför alltid staged diff; lagra produktionsuppgifter i driftmiljöns hemlighetshantering.

För första administratören kan `BOOTSTRAP_ADMIN_EMAIL` och `BOOTSTRAP_ADMIN_PASSWORD` sättas tillsammans. E-postadressen trimmas och normaliseras till gemener. Finns adressen redan lämnas hela kontot orört, även om det har en annan roll. Utelämna båda variablerna för att stänga av bootstrap; om bara en anges avbryts starten. Ta bort bootstrap-uppgifterna från driftmiljön efter att kontot skapats. Kör första bootstrap på en instans: samtidiga försök att skapa samma adress kan ge ett unikhetsfel, men skriver inte över ett befintligt konto.

## Backend med Docker

Kör hela testsviten från `backend` med `./mvnw test` (Windows: `.\mvnw.cmd test`). Testerna använder PostgreSQL via Testcontainers och kräver Docker. Bygg sedan från projektroten:

```sh
docker build -t maintenix-backend:local ./backend
```

Docker-bygget kräver BuildKit. Byggsteget använder den officiella Maven-imagen med Maven 3.9.16 och Java 21, låst till en digest. Vid versionsbyte, uppdatera även Maven Wrapper och kontrollera den nya imagens digest. BuildKit återanvänder Maven-beroenden på samma byggare. Separata GitHub-hostade runners delar inte denna cache.

I CI får Maven Wrapper upp till tre försök att starta Maven med synlig nedladdningsdiagnostik. Testsviten körs en gång utanför Docker-bygget eftersom Testcontainers behöver Docker. Slutimagen kör endast JAR-filen med Java 21 JRE som en användare utan root-behörighet.

Containern använder `SPRING_PROFILES_ACTIVE=prod` som standard. Sätt `DB_URL`, `DB_USERNAME`, `DB_PASSWORD` och `JWT_SECRET` i körmiljön enligt produktionsavsnittet ovan. Databasens värdnamn måste kunna nås från containern; `localhost` avser containern själv. Om variablerna redan finns i terminalmiljön kan imagen startas så här:

```sh
docker run --rm -p 127.0.0.1:8080:8080 --env SPRING_PROFILES_ACTIVE=prod --env DB_URL --env DB_USERNAME --env DB_PASSWORD --env JWT_SECRET maintenix-backend:local
```

`PORT` är valfri (standard `8080`); ändras den måste även portmappning och plattformens health check uppdateras. Bootstrap-variablerna är valfria och skickas endast in när ett första administratörskonto behövs. Inga hemligheter ska anges i Dockerfile eller byggargument.

`GET /actuator/health` är publik och returnerar endast övergripande status, exempelvis `{"status":"UP"}`. Databasens hälsa ingår; otillgänglig databas kan därför ge HTTP 503. `/actuator/info` kräver en giltig JWT med rollen `ADMIN`; automatiska info-bidrag är avstängda. Övriga Actuator-endpoints är avstängda och deras sökvägar nekas.

Vid kommande AWS/ECS-driftsättning ska ALB:s health check använda HTTP GET `/actuator/health` på applikationens port och förvänta HTTP 200. Ge starten tid för JVM, databasanslutning och Flyway-migreringar. Ingen Docker `HEALTHCHECK` ingår; kontrollen utförs av plattformen utan att extra HTTP-verktyg installeras i runtime-imagen.

## Amazon ECR och GitHub OIDC

Detta steg lagrar backendens Docker-image i ett privat ECR-repository. Det skapar ingen ECS-tjänst, databas, load balancer eller annan körmiljö. AWS-resurserna skapas en gång av en administratör; CI-rollen får endast logga in och läsa/publicera images i det angivna repositoryt.

### 1. Skapa ECR-repository

Använd AWS Console eller en autentiserad AWS CLI-session, exempelvis AWS CloudShell. Följande kommandon använder Bash. Välj samma AWS-konto och region för repositoryt och CI-konfigurationen:

```sh
aws sts get-caller-identity
aws ecr create-repository \
  --region <AWS_REGION> \
  --repository-name maintenix-backend \
  --image-tag-mutability IMMUTABLE \
  --image-scanning-configuration scanOnPush=true \
  --encryption-configuration encryptionType=AES256
```

Ersätt platshållarna före körning. Om repositoryt redan finns, återanvänd det och kontrollera att taggar är `IMMUTABLE` utan undantag och att scanning är aktiverad. Publicerade taggar är hela Git-commit-SHA:n; ingen `latest`-tagg används. Vid omkörning av samma commit behålls en redan publicerad image. För att publicera ett nytt bygge, exempelvis efter uppdatering av en basimage, använd en ny commit. Granska scan-resultaten före framtida driftsättning; scan-on-push blockerar inte automatiskt publiceringen. Images upptar lagring tills de tas bort; en enkel retention-policy kan läggas till senare.

### 2. Skapa OIDC-provider och begränsad IAM-roll

I IAM → Identity providers, lägg till en OpenID Connect-provider med URL `https://token.actions.githubusercontent.com` och audience `sts.amazonaws.com`. Återanvänd providern om den redan finns i kontot.

Skapa IAM-rollen `maintenix-github-ecr-push` med [trust-policyn](docs/aws/github-oidc-trust-policy.json). Ersätt `<AWS_ACCOUNT_ID>` med kontots 12 siffror. Lägg till [ECR-policyn](docs/aws/ecr-push-policy.json) som inline permissions policy och ersätt `<AWS_REGION>`, `<AWS_ACCOUNT_ID>` och `<ECR_REPOSITORY>` (exempelvis `maintenix-backend`). Koppla inte breda administratörs- eller ECR-full-access-policyer till rollen.

Trust-policyn kräver både audience `sts.amazonaws.com` och exakt subject `repo:Skittelz999/maintenix:ref:refs/heads/main`. Den tillåter inte pull requests, andra branches eller andra repositories. `ecr:GetAuthorizationToken` kräver resursen `*`; övriga rättigheter begränsas till detta ECR-repository. Rollen kan inte skapa eller radera repositories eller driftsätta tjänster.

GitHub har även ett subject-format med oföränderliga repository-/owner-ID:n. Maintenix skapades före 15 juli 2026 och använder därför det äldre standardformatet om ingen uttrycklig ändring gjorts. Om repositoryt har valt det nya formatet ska trust-policyn i stället matcha exakt `repo:Skittelz999@89460150/maintenix@1300915036:ref:refs/heads/main`. Kontrollera repositoryts OIDC-inställningar vid `AccessDenied`; ersätt aldrig subject-villkoret med en wildcard för att få inloggningen att fungera. Jobbet använder inget GitHub Environment, eftersom det skulle ändra subject-formatet. Se [GitHubs OIDC-referens](https://docs.github.com/en/actions/reference/security/oidc) och [AWS-konfiguration med OIDC](https://docs.github.com/en/actions/how-tos/secure-your-work/security-harden-deployments/oidc-in-aws).

Skydda `main` och granska ändringar i workflows: trust-policyn gäller jobb från denna branch, inte bara ett specifikt workflow. Endast publiceringsjobbet får `id-token: write`; övriga jobb behåller `contents: read`. AWS Actions är låsta till fullständiga commit-SHA:n.

### 3. Ange GitHub Actions-variabler

I repositoryts Settings → Secrets and variables → Actions → **Variables**, skapa följande repository variables:

| Variabel | Värde |
| --- | --- |
| `AWS_ACCOUNT_ID` | AWS-kontots 12 siffror |
| `AWS_REGION` | Regionen där ECR-repositoryt finns, exempelvis `eu-north-1` |
| `AWS_ROLE_ARN` | `arn:aws:iam::<AWS_ACCOUNT_ID>:role/maintenix-github-ecr-push` |
| `ECR_REPOSITORY` | Repositorynamnet, exempelvis `maintenix-backend`, inte dess URI |

Inga GitHub secrets behövs. Skapa inte `AWS_ACCESS_KEY_ID` eller `AWS_SECRET_ACCESS_KEY` som secrets. GitHub OIDC ger kortlivade AWS-sessioner; databasuppgifter och `JWT_SECRET` hör till den framtida körmiljön och används inte när imagen byggs eller publiceras. Om någon obligatorisk variabel saknas misslyckas publiceringsjobbet med ett tydligt fel.

### 4. Verifiera publiceringen

1. Efter AWS-konfigurationen, pusha en granskad ändring till `main` eller kör om det misslyckade CI-jobbet för den commit som införde workflowet. De befintliga testerna och byggkontrollerna måste lyckas innan `Publish Backend to ECR` startar.
2. Kontrollera att OIDC-inloggningen och ECR-pushen lyckas. Jobbets sammanfattning visar fullständig image-URI och dess `sha256`-digest. Vid behov kan AWS CloudTrail användas för att kontrollera `AssumeRoleWithWebIdentity` och sessionen `GitHubActions-<run_id>-<run_attempt>`.
3. Verifiera tagg och digest med en separat AWS-session som har läsrättigheter:

   ```sh
   aws ecr describe-images --region <AWS_REGION> \
     --repository-name maintenix-backend --image-ids imageTag=<FULL_GIT_COMMIT_SHA> \
     --query 'imageDetails[0].{Tags:imageTags,Digest:imageDigest}'
   ```

4. Kontrollera ECR:s scan-resultat. Kör om samma CI-run och verifiera att den befintliga taggens digest behålls. På en pull request ska test-/byggjobben köras medan publiceringsjobbet är `skipped`.

En lyckad lokal Docker-build verifierar imagen men inte IAM/OIDC eller ECR-pushen. Den första lyckade GitHub Actions-körningen i det riktiga AWS-kontot krävs för att verifiera hela flödet. Framtida deployment kan referera imagen med SHA-taggen eller digest; ingen deployment konfigureras här.

## AWS-nätverk med Terraform

[infra/terraform](infra/terraform/README.md) innehåller ett VPC i `eu-north-1`, publika och privata subnet över två AZ, routing och security groups för kedjan HTTPS → ALB → backend:8080 → PostgreSQL:5432. Dessutom ingår privat PostgreSQL 17 RDS på `db.t4g.micro` med krypterad lagring, tvingad TLS och RDS-hanterat lösenord i Secrets Manager. Databasen kör Single-AZ; privata subnet har ingen internetroute. Ingen applikation, ALB eller ECS skapas ännu. Demo-databasen raderas utan slutlig snapshot vid destroy; se guidens instruktioner för backup.

Se [Terraform-guiden](infra/terraform/README.md) för kortlivad AWS/SSO-autentisering, variabler, `init`, `plan`, `apply`, `destroy`, state-hantering och verifiering. Framtida Fargate-tasks använder publika subnet med `assign_public_ip = true` och utgående HTTPS för att slippa NAT Gateways och VPC endpoints. Inkommande backendtrafik tillåts fortfarande endast från ALB, och RDS förblir privat. Befintlig CI och ECR-publicering ändras inte.
