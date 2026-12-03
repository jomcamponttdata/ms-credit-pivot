# CI/CD — credit-service

Cada microservicio vive en su propio repositorio y se construye de forma independiente.

## Flujo

- `ci.yml`: en `push` a `feature/**` y `pull_request` a `master` ejecuta Checkstyle Google
  (`failsOnError=true`), `mvn verify` (tests + compuerta JaCoCo) y sube los reportes.
  JaCoCo exige **0.95** en INSTRUCTION/BRANCH/LINE/METHOD/CLASS.
- `cd.yml`: en `push` a `master` o tags `v*` reutiliza `ci.yml`, empaqueta el jar,
  construye la imagen con **Podman**, la publica en GHCR y aplica `k8s/deployment.yaml`.
  El deploy solo corre si el repositorio define la variable `DEPLOY_ENABLED=true`.

## Requisitos del repositorio

- `GITHUB_TOKEN`: lo provee GitHub Actions (permiso `packages: write`).
- `KUBE_CONFIG`: kubeconfig en base64, como secreto del repositorio.
- Variable `DEPLOY_ENABLED=true` para habilitar el despliegue.
- Entorno `dev` creado en Settings → Environments si querés aprobación manual.

## Imagen

```bash
./mvnw -B -ntp clean package -DskipTests
podman build -t credit-service:local .
podman run --rm -p 8083:8083 credit-service:local
```

La imagen corre como usuario no root y el jar es el repackaged de Spring Boot.

## Kubernetes and secrets

`k8s/deployment.yaml` uses `envFrom` with `configmap/credit-service-config` (optional) and a
dedicated ServiceAccount. Passwords are **never** committed: the Vault Agent Injector
mounts `/vault/secrets/env` from `secret/data/banking/credit-service/config`, and the container
sources that file before starting Java. The policy `banking-credit-service` only allows reading
that path. See `InstruccionesParteIII.md` in the infrastructure repo for init/unseal, per-environment
roles and rotation.
