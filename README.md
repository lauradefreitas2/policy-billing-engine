# Policy Billing Engine

[![CI](https://github.com/lauradefreitas2/policy-billing-engine/actions/workflows/ci.yml/badge.svg)](https://github.com/lauradefreitas2/policy-billing-engine/actions/workflows/ci.yml)

Motor de faturamento recorrente para seguros de dispositivos móveis, com **Java 21**, **Spring Boot 3.5**, PostgreSQL, RabbitMQ, Quartz e Keycloak. Arquitetura Hexagonal: domínio e aplicação são Java puro; HTTP, segurança, transações e persistência ficam nos adaptadores.

Versão: **2.0.0-SNAPSHOT**. O bump é **major** porque o webhook agora exige um contrato incompatível com a versão 1.5: ciclo, transação, valor, moeda e assinatura. A URL continua em `/api/v1`; isso **não** implica compatibilidade com o payload anterior. Coordenar a atualização do produtor do webhook antes do deploy.

## Regras de Negócio

- Toda apólice nasce `ACTIVE`, com cobertura `NEW_DEVICE_REPLACEMENT` e vencimento entre os dias 1 e 28.
- O primeiro vencimento é o dia contratado no mês da emissão, se ainda não passou; caso contrário, no mês seguinte. Não há cobrança retroativa anterior à emissão.
- Cada vencimento gera um `BillingCycle`, único por apólice e data, com valor e moeda fixados no momento da geração.
- `nextBillingDate` avança ao abrir o ciclo. Reexecuções do job não recriam a mensalidade; após indisponibilidade, ele recupera os meses vencidos ainda não gerados.
- Um ciclo só fica atrasado **no dia seguinte** ao vencimento, se não estiver pago. Uma mensalidade liquidada nunca fundamenta uma suspensão.
- A suspensão registra `suspendedAt`. Cancelamento por inadimplência exige pelo menos 10 dias de calendário em suspensão e dívida vencida ainda aberta.
- Pagamento integral da cobrança exata é obrigatório. A moeda suportada nesta versão é **BRL**; valores monetários devem ser positivos e caber em `NUMERIC(10,2)`, sem arredondamento silencioso.
- O pagamento remove a suspensão somente quando não restar dívida vencida. Se ainda existir ciclo não vencido aberto, o status fica `PENDING_PAYMENT`; caso contrário, `ACTIVE`.
- Apólice `CANCELED` não aceita uma nova liquidação nem é reativada. Um replay de recibo já confirmado apenas devolve o estado atual, sem alterá-lo.

O `transactionId` identifica a transação do provedor, não a tentativa de entrega HTTP. Repetir a mesma identidade e os mesmos dados é idempotente, inclusive em outro mês. Reutilizar a identidade com dados diferentes ou tentar liquidar novamente o mesmo ciclo com outra transação é rejeitado.

## API e Segurança

| Método e rota | Permissão |
| --- | --- |
| `POST /api/v1/policies` | JWT com `policies.write` |
| `GET /api/v1/policies/{id}` | JWT com `policies.read` |
| `GET /api/v1/policies/{id}/billing-cycles` | JWT com `policies.read` |
| `POST /api/v1/webhooks/payments` | Assinatura HMAC, independente de JWT |
| `GET /actuator/health` e subrotas | Público, sem detalhes em dev/prod |
| Demais endpoints expostos do Actuator | JWT com `operations.read` |

As permissões podem vir do claim OAuth2 `scope` ou das realm roles homônimas em `realm_access.roles` do Keycloak. Esses endpoints são operacionais: **não** implementam autorização por titular da apólice. Não conceda `policies.read/write` a clientes finais.

A consulta de ciclos retorna até 50 itens por padrão, máximo 100, em ordem decrescente de vencimento. Para continuar, envie `before=<dueDate do último item>` e `limit`.

### Webhook

```json
{
  "policyId": "22222222-2222-4222-8222-222222222222",
  "billingCycleId": "33333333-3333-4333-8333-333333333333",
  "transactionId": "provider-tx-0001",
  "amount": 99.90,
  "currency": "BRL",
  "status": "SUCCEEDED"
}
```

`PAID` também é aceito. Os IDs devem corresponder a uma apólice e a um ciclo realmente existentes; obtenha o ciclo pela consulta autenticada.

Headers obrigatórios:

- `X-Payment-Timestamp`: Unix timestamp, em segundos.
- `X-Payment-Signature`: `sha256=<HMAC-SHA256 hexadecimal>`.
- A entrada da assinatura é `timestamp + "." + bytes exatos do corpo`, com segredo `PAYMENT_WEBHOOK_SECRET`.
- Janela de validade: cinco minutos para cada lado. Ao reenviar, mantenha a identidade e os dados, mas gere novo timestamp e assinatura.
- Corpo máximo: 64 KiB. Modificar espaços, quebras de linha ou valores depois de assinar invalida a assinatura.

| HTTP | Significado |
| --- | --- |
| 200 | Liquidação aceita ou replay idêntico; resposta traz o estado atual da apólice |
| 400 | Payload inválido, precisão/escala inválida ou status não suportado |
| 401 | Assinatura ausente, incorreta ou fora da janela |
| 404 | Apólice inexistente |
| 409 | Conflito concorrente; repetir com a mesma identidade e nova assinatura |
| 413 | Corpo excede o limite |
| 422 | Violação de negócio: valor, ciclo, moeda, identidade ou apólice cancelada |

O segredo de demonstração existe **apenas** no perfil local. Dev/prod exigem configuração externa com pelo menos 32 caracteres. Este protocolo é próprio do portfólio; um gateway real exigirá adaptar a verificação ao contrato oficial dele.

## Consistência e Agendamentos

Os jobs selecionam IDs com filtros SQL, índices e paginação por cursor. Cada apólice é tratada em uma transação própria, com bloqueio pessimista da linha e revalidação após o bloqueio. O webhook usa o mesmo bloqueio; liquidação, recibo e atualização de status são atômicos. Uma falha de item não impede o processamento dos demais, mas faz a execução do job reportar falha.

Quartz usa **JDBC JobStore com clustering**, tabelas versionadas por Flyway e identificador de instância automático. Todos os nós de um cluster devem compartilhar banco, nome do scheduler, configuração e relógios sincronizados. Não conecte ambientes diferentes ao mesmo banco de negócio.

| Job | Local | Dev/prod |
| --- | --- | --- |
| Faturamento | Segundos 0 e 30 de cada minuto | 00:00 |
| Suspensão | Segundos 0 e 40 de cada minuto | 00:05 |
| Cancelamento | Segundos 0 e 45 de cada minuto | 00:15 |
| Outbox | A cada 5 segundos | A cada 5 segundos |

As datas de negócio e os crons usam `BILLING_ZONE=America/Recife` por padrão. Instantes de recebimento e eventos são persistidos como timestamps com fuso. Ajustes: `APP_BILLING_CRON`, `APP_BILLING_SUSPENSION_CRON`, `APP_BILLING_CANCELLATION_CRON`, `APP_BILLING_BATCH_SIZE` e `SCHEDULER_ENABLED`. Não troque o fuso de uma carteira existente sem avaliar as datas já persistidas.

### Transactional Outbox

Cancelamento e evento são gravados na mesma transação. O publicador reserva um evento com `FOR UPDATE SKIP LOCKED` e um lease de 30 segundos, confirma a reserva e só então chama o RabbitMQ, **sem transação de banco aberta durante a chamada ao broker**.

Após confirmação e roteamento, outra transação marca `PUBLISHED`. Falhas usam retry exponencial (10 segundos inicialmente, cinco falhas até `DEAD`). Leases expirados podem ser retomados; o token de posse impede um worker antigo de sobrescrever um novo.

A entrega é **at-least-once**, não exactly-once: uma queda após o broker confirmar pode causar republicação. Consumidores precisam deduplicar pelo `eventId`, também enviado como `messageId`.

- Exchange: `policy.events.exchange`; fila: `policy.canceled.queue`; routing key: `policy.canceled.key`.
- Métricas: `outbox.events` e `policies.created`; exportação em `/actuator/prometheus`.
- `/actuator/info` expõe informações geradas pelo Maven, incluindo a versão do build.
- `DEAD` representa estado terminal no banco, não uma DLQ do RabbitMQ. Reenvio manual exige investigação e procedimento operacional.

## Execução Local

Requisitos: Docker; Java 21 para executar fora do container; Python 3 apenas para o auxiliar de assinatura.

```bash
docker compose up --build
```

Ou execute a aplicação na máquina:

```bash
docker compose up -d postgres rabbitmq keycloak
SPRING_PROFILES_ACTIVE=local ./mvnw spring-boot:run
```

- Swagger: [http://localhost:8080/swagger-ui.html](http://localhost:8080/swagger-ui.html).
- Keycloak: [http://localhost:8081](http://localhost:8081), admin local `admin / admin`.
- Usuário local do Swagger: `teste / 123`, cliente `policy-engine-swagger`, Authorization Code + PKCE.
- RabbitMQ: [http://localhost:15672](http://localhost:15672), `guest / guest`.
- Health: [http://localhost:8080/actuator/health](http://localhost:8080/actuator/health).

Essas credenciais são exclusivamente locais. Um realm já importado **não** recebe as novas roles automaticamente: crie `policies.read`, `policies.write` e `operations.read`, conceda-as ao operador adequado e confirme que o client inclui o client scope `roles`. Obtenha um novo token após o ajuste.

Flyway aplica as migrações antes de o Hibernate validar o schema. **Não remova volumes para atualizar uma base com dados importantes.** A transição de 1.5 para 2.0 exige reconciliação descrita no [roteiro de produção](docs/production-validation.md).

### Teste Manual de Pagamento

1. No Swagger, autorize com o usuário local e emita uma apólice. Para cobrança imediata, escolha o dia atual se estiver entre 1 e 28; caso contrário, aguarde um vencimento válido ou use os testes automatizados.
2. Aguarde o job e consulte `GET /api/v1/policies/{id}/billing-cycles`. Registre o ID do ciclo, valor e moeda.
3. Adapte [examples/payment-webhook.json](examples/payment-webhook.json) com esses dados e uma transação inédita.
4. No ambiente local padrão, execute:

```bash
export PAYMENT_WEBHOOK_SECRET='local-demo-only-secret-change-before-deploy'
python3 scripts/payment_webhook.py --body examples/payment-webhook.json
python3 scripts/payment_webhook.py --body examples/payment-webhook.json --send
```

Sem `--send`, o auxiliar apenas mostra a requisição assinada. Com `--send`, envia os mesmos bytes e mostra o HTTP e a resposta. Nunca use o segredo local em ambiente remoto.

O webhook também pode ser chamado pelo Swagger preenchendo seus dois headers; é obrigatório assinar exatamente o JSON enviado, sem reformatá-lo depois. Para conferir o resultado, use as consultas do Swagger: o ciclo terá `paidAt`, e uma apólice sem outras dívidas ficará `ACTIVE`, com `suspendedAt=null`.

Repita o envio sem mudar o `transactionId`: não deve surgir outro recibo. Aguarde uma nova execução do faturamento: a mesma mensalidade não pode voltar a pendente. O cenário de reativação de suspensa é validado com datas controladas na suíte; não altere o relógio nem datas de clientes em produção.

## Testes

```bash
# Unitários, contratos HTTP isolados e arquitetura; não exige Docker
./mvnw test

# Suíte completa, incluindo PostgreSQL 16 e RabbitMQ reais via Testcontainers
./mvnw clean verify

# Regressão de independência de ordem e execução no fuso do runner
./mvnw clean verify -Dfailsafe.runOrder=alphabetical -Duser.timezone=UTC
./mvnw verify -Dfailsafe.runOrder=reversealphabetical -Duser.timezone=UTC

python3 -m unittest discover -s scripts -p 'test_*.py'
```

Docker precisa estar disponível; integrações não são silenciosamente ignoradas. Surefire executa `*Test`; Failsafe executa `*IT`. As tabelas de testes HTTP e de persistência ficam em schemas separados para evitar dependência da ordem de execução.

Cenários cobertos: pagamento e reexecução no mesmo dia; dia seguinte sem suspensão indevida; replay de mês anterior; múltiplas dívidas; duplicatas concorrentes; pagamento versus jobs; rollback de liquidação e outbox; paginação; precisão monetária; assinatura e permissões; mensagens confirmadas e não roteadas; retry e lease; upgrade de schema legado; persistência do Quartz após reinício. ArchUnit verifica as dependências entre camadas.

Relatórios: `target/surefire-reports`, `target/failsafe-reports` e [JaCoCo](target/site/jacoco/index.html), gerado por `verify`. Cobertura ajuda a localizar lacunas; não substitui as verificações de comportamento.

## CI, Deploy e Limites

GitHub Actions roda `clean verify` e testes do auxiliar nos PRs para `main`. Os relatórios ficam disponíveis como artefatos. Após merge/push aprovado na `main`, publica a imagem GHCR com tags `development` e `sha-<commit>`. **Build da imagem não é deploy automático em produção.**

- [Ambiente remoto de desenvolvimento](docs/remote-development.md).
- [Migração, validação em produção, rollback e releases](docs/production-validation.md).

Ainda fora do escopo: integração com gateway real, estornos/pagamentos parciais, autorização por titular, rotação de segredo sem interrupção, política de retenção dos recibos, consumidor idempotente completo, alertas e ensaios de carga/failover multi-nó. A suite não comprova capacidade para qualquer volume ou disponibilidade de produção.
