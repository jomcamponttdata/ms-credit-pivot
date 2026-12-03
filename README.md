# ms-credit

Creditos y tarjetas de credito: alta, pagos por tercero, deuda vencida y eventos de morosidad.

## Stack y persistencia

- **Stack:** WebFlux + RxJava 3 + R2DBC + Resilience4j + OpenAPI generado
- **Persistencia:** PostgreSQL credit_db (credits, credit_cards).
- **Puerto:** 8083
- **Contrato OpenAPI:** ver `src/main/resources/openapi/`

## Endpoints principales

- `POST /api/v1/credits`
- `GET /api/v1/credits`
- `POST /api/v1/credits/{id}/payments`
- `POST /api/v1/credits/overdue-scan`
- `POST /api/v1/credit-cards`
- `POST /api/v1/credit-cards/{id}/payments`

## Configuracion

Variables de entorno: `CREDIT_SERVICE_PORT, CREDIT_DB_PASSWORD, CREDIT_R2DBC_URL, CONFIG_SERVER_URL, EUREKA_SERVER_URL, KAFKA_BOOTSTRAP_SERVERS, CREDIT_OVERDUE_GRACE_DAYS, CUSTOMER_SERVICE_URL, TRANSACTION_SERVICE_URL`.
Los valores por defecto de desarrollo estan en `application.yml`; la configuracion centralizada
en `config-server/src/main/resources/config/` del repositorio de infraestructura.

El pagador se toma del header confiable X-Customer-Id inyectado por el Gateway. Compensacion saga ante fallo confirmado del movimiento.

## Arranque

```powershell
.\mvnw.cmd -B -ntp clean package
.\mvnw.cmd -jar target/ms-credit-0.0.1-SNAPSHOT.jar
```

## Calidad

```powershell
.\mvnw.cmd -B -ntp checkstyle:check
.\mvnw.cmd -B -ntp verify
```

CI/CD: ver `CI-CD.md`. Instrucciones completas de la plataforma: `InstruccionesParteIII.md` en la raiz.
