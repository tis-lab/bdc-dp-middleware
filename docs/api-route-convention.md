# Cohort Builder API Route Convention

## Purpose

This document defines the initial HTTP route convention for the Data Portal Cohort Builder middleware and its integration with DP-Core.

Related task: [BDC-Portal #135](https://github.com/tis-lab/BDC-Portal/issues/135).

## Route structure

Cohort Builder application requests use:

```text
/api/cb/{access}/query
```

| Segment | Meaning |
|---|---|
| `/api` | Data Portal API prefix |
| `/cb` | Cohort Builder service |
| `/open` | Operations available without requiring a signed-in user |
| `/auth` | DP-Core-authenticated operations |
| `/query` | GraphQL HTTP endpoint |

GraphQL operations are selected in the request body. They do not have separate HTTP paths. For example, `terms`, `autocomplete`, `summary`, and `search` use `POST /api/cb/open/query`.

## Request routing

The UI sends requests through DP-Core to the Cohort Builder middleware. DP-Core forwards the complete application path unchanged:

| UI request to DP-Core | Path received by Cohort Builder middleware |
|---|---|
| `/api/cb/open/query` | `/api/cb/open/query` |
| `/api/cb/auth/query` | `/api/cb/auth/query` |

DP-Core must preserve the POST method, GraphQL request body, and content type. The response body and HTTP status should be returned to the client without changing the GraphQL response structure.

## Implemented routes

| Method | Path | Current behavior |
|---|---|---|
| POST | `/api/cb/open/query` | Executes public GraphQL operations |
| POST | `/api/cb/auth/query` | Executes GraphQL after DP-Core authenticates upstream; search uses api_counting |
| GET | `/cb/graphiql` | Development query console, when enabled |
| GET | `/actuator/health` | Application health |
| GET | `/actuator/health/liveness` | OpenShift liveness probe |
| GET | `/actuator/health/readiness` | OpenShift readiness probe |

Health endpoints are operational routes and remain outside `/api/cb/`. They should be used by the platform directly; this convention does not require exposing them through DP-Core.

GraphiQL is a development tool and is not part of the frontend application's API contract.

## Public GraphQL operations

The public endpoint provides the following operations:

| Operation | Purpose |
|---|---|
| `health` | Process status |
| `terms` | Concept search, including available harmonized catalog information |
| `autocomplete` | Concept suggestions from Monarch |
| `summary` | Class-first summary response using Elasticsearch in the `dev` implementation |
| `search` | Class-first summary response using PostgreSQL |

The v1 deployment uses packaged synthetic files for `summary`. Changing the summary backend does not change the HTTP route convention.

The `/open/` route does not require login and does not establish a user's identity. A signed-in user may also call public operations, but including credentials does not grant additional access through this route.

Only data approved for public access should be served through `/open/`.

## Authenticated route

`POST /api/cb/auth/query` executes the GraphQL request after DP-Core authenticates and checks it upstream. No RAS object, middleware OIDC setup or permission object is required for this MVP. The search operation selects api_counting from server-controlled context. Client headers or extensions cannot upgrade a public-route request.

DP-Core must control access to this route through the deployment boundary; the middleware does not independently verify a caller who bypasses DP-Core. authorized study-permission handling is a later tier and is not implemented. See `DP_CORE_ACCESS_CONTRACT.md`.

## Request and response format

Clients send GraphQL requests as JSON:

```http
POST /api/cb/open/query
Content-Type: application/json
```

```json
{
  "query": "query ServiceHealth { health { status } }",
  "variables": {}
}
```

An application response may contain `data`, `errors`, or both. Clients must inspect the GraphQL response body rather than treating HTTP 200 alone as confirmation that an operation succeeded.


## Configuration

The public endpoint is configured in `application.properties`:

```properties
spring.graphql.http.path=/api/cb/open/query
```

The authenticated transport is mapped separately in:

```text
src/main/java/gov/nih/nhlbi/bdc/dataportal/cohortbuilder/routing/DpCoreAuthQueryController.java
```

Changing `spring.graphql.http.path` does not move that controller's route.

## Verification

The existing `CohortBuilderRoutingTest` verifies:

- Public GraphQL requests succeed at `/api/cb/open/query`.
- The authenticated transport executes GraphQL without requiring RAS objects or parsing credentials; DP-Core owns authentication.
- The authenticated response includes `Cache-Control: no-store`.
- Liveness and readiness paths remain available.
- GraphiQL targets the public endpoint when enabled.

Routing test can be executed with:

```powershell
mvn test "-Dtest=CohortBuilderRoutingTest"
```