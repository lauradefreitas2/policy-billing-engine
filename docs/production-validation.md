# Migracao e validacao em producao

## Escopo

A versao 2.0 altera o contrato de pagamento e adiciona tabelas de ciclos, recibos e Quartz.
O webhook usa um protocolo HMAC proprio; nao e ainda uma integracao homologada com um gateway.
Valide primeiro em homologacao com dados sinteticos e uma copia anonimizada do schema legado.
Nao envie confirmacoes ficticias para apolices de clientes.

## Configuracao

Use as variaveis de banco, RabbitMQ, JWT e URLs descritas em
[remote-development.md](remote-development.md), com credenciais e servicos exclusivos de producao.
Nao use o perfil local nem as credenciais do Compose.

Configuracao adicional:

| Variavel | Valor/uso |
| --- | --- |
| SPRING_PROFILES_ACTIVE | prod |
| PAYMENT_WEBHOOK_SECRET | Segredo aleatorio exclusivo do ambiente, no minimo 32 caracteres |
| BILLING_ZONE | America/Recife, salvo decisao explicita de negocio |
| SCHEDULER_ENABLED | false durante a migracao/reconciliacao; true apos aprovacao |
| API_DOCS_ENABLED | false por padrao; habilitar temporariamente apenas com acesso restrito |
| APP_BILLING_BATCH_SIZE | 100 por padrao, permitido entre 1 e 1000 |
| APP_OUTBOX_BATCH_SIZE | 50 por padrao |
| APP_OUTBOX_MAX_ATTEMPTS | 5 por padrao |
| APP_OUTBOX_RETRY_DELAY | 10s por padrao |

Injete o segredo via gerenciador de segredos, nao por argumento de comando, Git ou logs.
O produtor e a API devem usar o mesmo segredo e ter relogios sincronizados.
Esta versao aceita uma chave por vez: coordenar a rotacao e os reenvios do produtor.
Nao misture perfis local/dev com prod.

Exponha somente HTTPS para API e Keycloak. Banco, AMQP e consoles administrativos devem
permanecer privados. Restrinja trafego e tamanho de requisicoes tambem no proxy.
Permissoes operacionais:

- policies.write: emissao de apolice.
- policies.read: consulta de qualquer apolice/ciclo. Nao e permissao de cliente final.
- operations.read: Actuator info, metrics e prometheus.

Em realms existentes, crie e atribua as roles explicitamente; a importacao inicial
nao atualiza o realm existente. O client deve incluir o client scope roles.
Solicite um novo token depois de alterar as permissoes.

## Upgrade de 1.5 para 2.0

1. Aprove o novo contrato com o produtor: policyId, billingCycleId, transactionId,
   amount, currency e status, com os dois headers HMAC. A rota antiga nao aceita mais
   somente policyId/status.
2. Registre imagem/digest e schema atuais. Faca backup consistente do banco e
   teste a restauracao em um ambiente separado. Registre tambem eventos ainda pendentes.
3. Interrompa as instancias antigas e bloqueie temporariamente escritas HTTP no proxy.
   Pause entregas do produtor mantendo a fila de reenvio. Nao rode 1.5 e 2.0 juntas.
4. Inicie uma instancia 2.0 com SCHEDULER_ENABLED=false e sem liberar trafego de negocio.
   Isso desliga inclusive a publicacao do outbox, mas nao bloqueia HTTP por si so.
   Flyway aplicara V4, V5 e V6; Hibernate validara as entidades.
5. Reconcilie os dados antes de habilitar jobs ou pagamentos.
6. Atualize as roles do Keycloak e o produtor. Valide o ambiente conforme a secao seguinte.
7. Apos aprovacao, habilite SCHEDULER_ENABLED=true, libere trafego e retome entregas.
   Reenvios devem usar a identidade original da transacao, com timestamp/assinatura novos.

### Limitacao do historico legado

A base 1.5 nao registra qual mensalidade foi paga. Nenhuma migracao consegue recuperar
esse historico com certeza a partir de ACTIVE/PENDING_PAYMENT/SUSPENDED.

A V4 preserva as apolices e:

- Define next_billing_date para o proximo vencimento estritamente futuro, usando
  America/Recife no momento da migracao. Para ACTIVE, nao inventa recibos ou ciclos pagos.
- Para PENDING_PAYMENT/SUSPENDED, cria apenas UM ciclo aberto inferido do ultimo
  vencimento, tomando suspended_at como referencia quando existe.
- Nao reconstrui meses adicionais em atraso nem pagamentos anteriores.

Esses valores sao uma base tecnica, nao uma reconciliacao financeira. Compare com os
registros do provedor, corrija ciclos/next_billing_date/status em uma operacao auditada
e confira os timestamps de suspensao antes de liberar o sistema. Suspensoes antigas
podem ser canceladas imediatamente quando os jobs forem habilitados.
Se outro fuso comercial for usado, revise tambem as datas inferidas pela migracao.
Nao marque todas as apolices como pagas nem apague o banco para contornar divergencias.

## Validacao Sem Alterar Clientes

### Verificacoes de leitura

1. GET /actuator/health deve responder 200 com status UP, sem detalhes internos.
2. GET /actuator/info sem JWT deve responder 401; com JWT sem operations.read, 403.
3. Com operations.read, confira build.version e app.version: ambos devem acompanhar
   a versao Maven implantada.
4. Confirme que /swagger-ui.html e /v3/api-docs nao disponibilizam documentacao
   quando API_DOCS_ENABLED=false. Para testar via Swagger remoto, habilite explicitamente
   e restrinja acesso no proxy/VPN; a interface/documentacao nao exige JWT para abrir.
5. Confira no banco a validacao Flyway e o scheduler:

```sql
SELECT version, description, success
FROM flyway_schema_history ORDER BY installed_rank;

SELECT sched_name, trigger_name, cron_expression, time_zone_id
FROM qrtz_cron_triggers ORDER BY trigger_name;

SELECT sched_name, instance_name, last_checkin_time
FROM qrtz_scheduler_state;

SELECT status, count(*) FROM outbox_events GROUP BY status;
```

Os crons normais de faturamento, suspensao e cancelamento sao 00:00, 00:05 e 00:15,
no fuso comercial. SCHEDULER_ENABLED=false deixa o scheduler parado; nao espere check-ins.
Nao configure spring.quartz.jdbc.initialize-schema=always: Flyway e o dono do schema.
Nao edite diretamente tabelas qrtz_* com o cluster executando.

### Pagamento de smoke test

Somente com aprovacao operacional, use uma apolice sintetica identificada e excluida
dos processos comerciais externos. O calendario deve gerar um ciclo real de teste;
nao antecipe jobs globais nem altere datas de clientes para acelerar o teste.

1. Emita a apolice com policies.write.
2. Consulte GET /api/v1/policies/{id}/billing-cycles com policies.read.
3. Preencha examples/payment-webhook.json com o ciclo retornado, valor exato e
   transactionId exclusivo. Em uma integracao real, a confirmacao deve vir do provedor.
4. Com PAYMENT_WEBHOOK_SECRET injetado de forma segura, visualize antes de enviar:

```bash
python3 scripts/payment_webhook.py --url https://api.seu-dominio.example --body examples/payment-webhook.json
# Somente quando a mutacao estiver aprovada:
python3 scripts/payment_webhook.py --url https://api.seu-dominio.example --body examples/payment-webhook.json --send
```

5. Espere 200; consulte novamente a apolice e os ciclos. Sem outras dividas abertas,
   o estado deve ser ACTIVE, suspendedAt deve estar nulo e paidAt preenchido.
6. Repita o mesmo pagamento com nova assinatura. Deve continuar existindo apenas um
   recibo. Nao gere outro transactionId para uma retransmissao.
7. Verifique que a mensalidade nao volta a pendente na proxima execucao e nao causa
   suspensao no dia seguinte. Reativacao de suspensa e cancelamento devem ser ensaiados
   em homologacao com carteira sintetica, nao acelerando o relogio de producao.
8. Para o outbox, use um cancelamento sintetico aprovado em homologacao: espere o
   mesmo eventId no banco e messageId no broker, com estado PUBLISHED.

No Swagger, a mesma assinatura funciona somente para os bytes exatos do JSON assinado.
Nunca cole o segredo em um campo do Swagger: apenas timestamp e assinatura.
O auxiliar nao segue redirects, nao envia por padrao e exige HTTPS fora de localhost.

## Falhas e Operacao

- 401 no webhook: confira bytes, chave, headers, relogio e janela de cinco minutos.
- 409: repetir a mesma transacao com nova assinatura e backoff.
- 422: investigar dados/estado; nao trocar a identidade para forcar uma nova liquidacao.
- RETRY/DEAD no outbox: conferir conectividade, exchange e binding. Nao marcar PUBLISHED
  manualmente sem confirmacao do broker. Um reenvio deve preservar eventId.
- PUBLISHING com lease expirado: outro ciclo do publicador pode retomar. Uma queda
  apos confirmacao pode duplicar mensagens; o consumidor deve deduplicar.

Os testes verificam PostgreSQL/RabbitMQ reais, concorrencia e restart do Quartz.
Ainda e necessario ensaio de carga, falhas de rede e failover com multiplas replicas
antes de assumir SLOs. Configure alertas para falhas dos jobs, idade do outbox e eventos DEAD.

## Rollback e Releases

Nao faca downgrade automatico para 1.5 depois de aceitar pagamentos em 2.0:
o codigo antigo desconhece ciclos/recibos e pode voltar a suspender apolices pagas.
Em incidente, bloqueie escritas, pause jobs/produtor e prefira uma correcao progressiva.
Restaurar o backup exige reconciliar todos os pagamentos e eventos posteriores ao backup;
nao descarte entregas ou dados financeiros sem um plano aprovado.

GitHub Releases pode ser usado para registrar versao, notas e instrucoes de migracao.
Nao cria infraestrutura, nao publica uma tag de imagem v2.0.0 e nao faz deploy por si so.
O workflow atual publica imagens apenas no push aprovado da main, com development e
sha-<commit>. Para uma release estavel, remova SNAPSHOT, revise e teste, registre o
digest da imagem aprovada e publique a tag/release v2.0.0. Promocao para producao deve
ter aprovacao explicita e usar digest, evitando depender da tag mutavel development.

## Referencias

- [Spring Boot: precedencia de configuracao/imports](https://docs.spring.io/spring-boot/3.5/reference/features/external-config.html#importing-additional-data).
- [Spring Boot: Quartz e inicializacao de schema](https://docs.spring.io/spring-boot/3.5/reference/io/quartz.html).
- [Quartz: clustering JDBC](https://www.quartz-scheduler.org/documentation/quartz-2.3.0/configuration/ConfigJDBCJobStoreClustering.html).
- [Keycloak: roles nos tokens](https://www.keycloak.org/docs/latest/server_admin/index.html).
