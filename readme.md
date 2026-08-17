# Cofre de Gravações API

API REST desenvolvida em MuleSoft Runtime 4 para ingestão segura, validação criptográfica de tokens e processamento assíncrono de gravações de atendimento com persistência no MongoDB Atlas.

---

## 1. Visão Arquitetural

A arquitetura foi concebida sob o padrão de **processamento assíncrono desacoplado**, garantindo resposta imediata na camada HTTP e resiliência a falhas transitórias de infraestrutura.

### Diagrama de Fluxo

```text
[Cliente / URA]
       │
       ├─► 1. POST /api/gravacoes ─────────────────────┐
       │   (Cria registro PENDING)                     ▼
       │   (Gera Token HMAC-SHA256)            [MongoDB Atlas]
       │   (Retorna Token + ID - HTTP 201)             ▲
       │                                               │ (Status PENDING)
       │                                               │
       ├─► 2. POST /api/gravacoes/{id}/confirmar       │
       │   (Validação Criptográfica + TTL)             │
       │   (Despacho para Fila VM)                     │
       │   (Retorno Imediato HTTP 202 Accepted)        │
       │         │                                     │
       │         ▼                                     │
       │   [Mule VM: gravacoes-confirmadas-queue]      │
       │         │                                     │
       │         ▼                                     │
       │   (VM Listener Assíncrono)                    │
       │   (Retry Policy: until-successful 3x) ────────┤
       │         │                                     │ (Update -> CONCLUIDO)
       │         ├─► [Falhas Esgotadas]                ▼
       │         │   (On Error Continue)          [MongoDB Atlas]
       │         │
       │         ▼
       │   [Dead Letter Queue: gravacoes-dlq]
       │
       └─► 3. GET /api/gravacoes?page=1&size=10&status=CONCLUIDO
           (Consulta Paginada e Projeção JSON)
```

---

## 2. Decisões Técnicas e Padrões Adotados

* **Assinatura HMAC-SHA256 Stateless:**
  * Implementação nativa Java (`HmacTokenService`) utilizando `javax.crypto.Mac` sem sobrecarga de bibliotecas externas.
  * Estrutura do token: `Base64(UUID:Timestamp).AssinaturaHexadecimal`.
  * **TTL Estrito de 5 Minutos (300s):** O timestamp embutido no payload assinado garante expiração temporal determinística sem necessidade de armazenamento de estado em cache (Redis/Memcached).

* **Processamento Não-Bloqueante com VM Connector:**
  * O endpoint de confirmação responde `202 Accepted` imediatamente após validar a integridade do token, evitando manter conexões HTTP abertas durante operações de I/O de banco de dados.

* **Resiliência e Tolerância a Falhas:**
  * **Política de Retentativas:** Bloco `until-successful` com 3 tentativas e intervalo de 1000ms para mitigar indisponibilidades transitórias de rede.
  * **Dead Letter Queue (DLQ):** Eventos que esgotam as tentativas são capturados pelo `error-handler` e direcionados à fila `gravacoes-dlq` com payload íntegro para rastreabilidade e reprocessamento posterior.

* **Persistência NoSQL (MongoDB Atlas):**
  * Manipulação direta de documentos no formato BSON/JSON.
  * Paginação tratada via DataWeave em memória para controle preciso de `page`, `size` e `total`.

---

## 3. Especificação dos Endpoints

### 1. Criar Registro de Gravação
* **Método / Rota:** `POST /api/gravacoes`
* **Request Body:**
```json
{
  "atendimentoId": "AT-2026-001",
  "origem": "URA_CENTRAL",
  "tipo": "AUDIO_VOZ",
  "canal": "INBOUND"
}
```
* **Status de Retorno:** `201 Created`
* **Response Body:**
```json
{
  "id": "0a6f4fe7-26ef-49b4-9709-b75d72dc8e9a",
  "uploadToken": "MGE2ZjRmZTctMjZlZi00OWI0LTk3MDktYjc1ZDcyZGM4ZTlhOjE3ODY5OTQxNjA5MzY=.27a1b4...",
  "expiresInSeconds": 300,
  "status": "PENDING"
}
```

---

### 2. Confirmar Upload da Gravação
* **Método / Rota:** `POST /api/gravacoes/{id}/confirmar`
* **Request Body:**
```json
{
  "token": "MGE2ZjRmZTctMjZlZi00OWI0LTk3MDktYjc1ZDcyZGM4ZTlhOjE3ODY5OTQxNjA5MzY=.27a1b4..."
}
```
* **Status de Retorno:**
  * `202 Accepted`: Token íntegro e evento despachado para a fila.
  * `403 Forbidden`: Token inválido, violado ou expirado.

---

### 3. Listagem Paginada de Gravações
* **Método / Rota:** `GET /api/gravacoes?page=1&size=10&status=CONCLUIDO`
* **Status de Retorno:** `200 OK`
* **Response Body:**
```json
{
  "page": 1,
  "size": 10,
  "total": 1,
  "data": [
    {
      "_id": "0a6f4fe7-26ef-49b4-9709-b75d72dc8e9a",
      "atendimentoId": "AT-2026-001",
      "origem": "URA_CENTRAL",
      "tipo": "AUDIO_VOZ",
      "canal": "INBOUND",
      "status": "CONCLUIDO",
      "createdAt": "2026-08-17T18:36:00.936Z",
      "updatedAt": "2026-08-17T18:36:30.864Z"
    }
  ]
}
```

---

## 4. Testes Automatizados (MUnit)

A suíte `cofre-gravacoes-test-suite.xml` valida 100% dos fluxos críticos de negócio com dependências externas isoladas via mock:

* `test-geracao-token-happy-path`: Validação de contrato e atributos da criação da gravação.
* `test-token-expirado-retorna-403`: Bloqueio de tokens expirados ou adulterados.
* `test-confirmacao-sucesso-retorna-202`: Despacho assíncrono com mock de publicação na VM.
* `test-falha-mongo-aciona-retry`: Simulação de falha de conexão (`MONGO:CONNECTIVITY`), esgotamento de 3 retries e direcionamento à DLQ.

### Execução dos Testes via Maven
```bash
mvn clean test
```