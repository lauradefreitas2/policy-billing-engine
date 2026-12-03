# Ambiente remoto de desenvolvimento

Este documento descreve o ambiente `development` recomendado no Railway. Ele mantém PostgreSQL e RabbitMQ privados e publica somente a API e o Keycloak.

## Topologia

```text
Internet
  |-- HTTPS --> App
  `-- HTTPS --> Keycloak

Rede privada Railway
  App ------> PostgreSQL
   |--------> RabbitMQ
   `--------> Keycloak (JWK Set)

  Keycloak -> PostgreSQL (schema keycloak)
```

Quartz agora usa armazenamento JDBC com clustering. Réplicas do mesmo ambiente devem compartilhar banco, nome do scheduler, configuração e relógios sincronizados. Comece com uma réplica e valide carga/failover antes de ampliar. Não compartilhe banco de negócio entre ambientes.

## 1. Publicação da aplicação

Depois de um push aprovado na `main`, o GitHub Actions publica duas tags no GitHub Container Registry:

- `ghcr.io/lauradefreitas2/policy-billing-engine:development`
- `ghcr.io/lauradefreitas2/policy-billing-engine:sha-<commit>`

A tag por SHA identifica o commit; fixe o digest para garantir a identidade da imagem implantada. A tag `development` acompanha o último build aprovado da `main`. O rollback precisa considerar as migrações e os pagamentos já recebidos.

Uma opção é conectar o serviço App ao repositório GitHub e configurar a espera pelos checks da CI. Nesse modo, o serviço recompila o commit aprovado. Confira na plataforma o suporte e as condições do seu plano para imagens privadas e credenciais de registry; este repositório não provisiona nem contrata infraestrutura.

## 2. Projeto Railway

Crie um projeto `policy-billing-engine` e um ambiente `development` na região `US East`. Adicione estes serviços:

1. `Postgres`: banco PostgreSQL do catálogo Railway.
2. `RabbitMQ`: imagem `rabbitmq:4.3.6-management`.
3. `Keycloak`: este repositório GitHub, usando `docker/keycloak/Dockerfile.remote`.
4. `App`: este repositório GitHub, usando o `Dockerfile` da raiz.

Anexe um volume ao RabbitMQ em `/var/lib/rabbitmq`. Não habilite acesso público para PostgreSQL nem para a porta AMQP do RabbitMQ.

Antes de iniciar o Keycloak, crie o schema dedicado no Postgres:

```sql
CREATE SCHEMA IF NOT EXISTS keycloak;
```

## 3. Domínios

Gere um domínio Railway para `App` na porta `8080` e outro para `Keycloak` na porta `8080`. Nos exemplos abaixo, substitua:

- `<APP_PUBLIC_URL>` pela URL HTTPS da aplicação, sem barra final.
- `<KEYCLOAK_PUBLIC_URL>` pela URL HTTPS do Keycloak, sem barra final.

## 4. Variáveis do RabbitMQ

Gere valores fortes e armazene-os somente nas variáveis do Railway:

```dotenv
RABBITMQ_DEFAULT_USER=policy_app
RABBITMQ_DEFAULT_PASS=<secret>
```

## 5. Variáveis do Keycloak

```dotenv
KC_DB=postgres
KC_DB_URL=jdbc:postgresql://${{Postgres.PGHOST}}:${{Postgres.PGPORT}}/${{Postgres.PGDATABASE}}
KC_DB_SCHEMA=keycloak
KC_DB_USERNAME=${{Postgres.PGUSER}}
KC_DB_PASSWORD=${{Postgres.PGPASSWORD}}
KC_HTTP_ENABLED=true
KC_PROXY_HEADERS=xforwarded
KC_HOSTNAME=<KEYCLOAK_PUBLIC_URL>
KC_BOOTSTRAP_ADMIN_USERNAME=<admin-user>
KC_BOOTSTRAP_ADMIN_PASSWORD=<secret>
APP_PUBLIC_URL=<APP_PUBLIC_URL>
DEV_TEST_USERNAME=<test-user>
DEV_TEST_EMAIL=<test-email>
DEV_TEST_USER_PASSWORD=<secret>
JAVA_OPTS_KC_HEAP=-Xms128m -Xmx512m
```

O realm é importado somente quando ainda não existe no banco. Alterar essas variáveis depois da primeira inicialização não atualiza automaticamente usuários ou clients existentes.

## 6. Variáveis da aplicação

```dotenv
SPRING_PROFILES_ACTIVE=dev
PAYMENT_WEBHOOK_SECRET=<segredo-aleatorio-exclusivo-com-pelo-menos-32-caracteres>
BILLING_ZONE=America/Recife
SCHEDULER_ENABLED=true
SPRING_DATASOURCE_URL=jdbc:postgresql://${{Postgres.PGHOST}}:${{Postgres.PGPORT}}/${{Postgres.PGDATABASE}}
SPRING_DATASOURCE_USERNAME=${{Postgres.PGUSER}}
SPRING_DATASOURCE_PASSWORD=${{Postgres.PGPASSWORD}}
SPRING_RABBITMQ_HOST=${{RabbitMQ.RAILWAY_PRIVATE_DOMAIN}}
SPRING_RABBITMQ_PORT=5672
SPRING_RABBITMQ_USERNAME=${{RabbitMQ.RABBITMQ_DEFAULT_USER}}
SPRING_RABBITMQ_PASSWORD=${{RabbitMQ.RABBITMQ_DEFAULT_PASS}}
SPRING_SECURITY_OAUTH2_RESOURCESERVER_JWT_ISSUER_URI=<KEYCLOAK_PUBLIC_URL>/realms/policy-realm
SPRING_SECURITY_OAUTH2_RESOURCESERVER_JWT_JWK_SET_URI=http://${{Keycloak.RAILWAY_PRIVATE_DOMAIN}}:8080/realms/policy-realm/protocol/openid-connect/certs
APP_OPENAPI_SERVER_URL=<APP_PUBLIC_URL>
APP_OPENAPI_OAUTH_ISSUER_URI=<KEYCLOAK_PUBLIC_URL>/realms/policy-realm
JAVA_TOOL_OPTIONS=-XX:MaxRAMPercentage=75.0
```

O outbox usa lotes de 50 eventos, cinco tentativas e retry exponencial iniciado em 10 segundos. Ajuste apenas se a carga exigir:

```dotenv
APP_OUTBOX_BATCH_SIZE=50
APP_OUTBOX_MAX_ATTEMPTS=5
APP_OUTBOX_RETRY_DELAY=10s
```

Configure o health check do serviço App como `/actuator/health`, com timeout de pelo menos 120 segundos, e a política de reinício como `ON_FAILURE`. Dev usa os crons diários, não os intervalos acelerados locais. Na atualização de uma base 1.5, use inicialmente `SCHEDULER_ENABLED=false` e siga a reconciliação em [production-validation.md](production-validation.md).

Realms já existentes precisam das roles `policies.read`, `policies.write` e `operations.read`, atribuídas conforme a função do operador. O client deve incluir o client scope `roles`. O usuário do import remoto recebe leitura/escrita de apólices, mas não acesso operacional ao Actuator por padrão.

## 7. Validação

Depois do deploy, valide nesta ordem:

1. `<KEYCLOAK_PUBLIC_URL>/realms/policy-realm/.well-known/openid-configuration` retorna o documento OpenID Connect.
2. `<APP_PUBLIC_URL>/actuator/health` retorna `UP` sem detalhes internos.
3. `<APP_PUBLIC_URL>/swagger-ui.html` abre e autentica pelo Keycloak.
4. `POST /api/v1/policies` persiste uma apólice no PostgreSQL.
5. RabbitMQ recebe o evento depois do fluxo de cancelamento e o registro correspondente fica `PUBLISHED` em `outbox_events`.
6. `/actuator/info` sem token retorna `401`.
7. Um JWT sem a permissão requerida retorna `403`; com `operations.read`, o Actuator informa a versão atual do build.
8. O webhook sem assinatura retorna `401`. Para um pagamento válido, use um ciclo real e o auxiliar de assinatura descrito no README.

## Releases

O ambiente `development` acompanha a `main`; GitHub Releases não devem disparar esse deploy.

Quando `2.0.0-SNAPSHOT` estiver pronta para estabilização, remova o sufixo `SNAPSHOT` após revisão e testes e publique a tag/release `v2.0.0`. Isso não dispara um deploy nem cria uma imagem com tag de release no workflow atual. Produção deve promover um digest aprovado e seguir o [roteiro de migração e validação](production-validation.md).
