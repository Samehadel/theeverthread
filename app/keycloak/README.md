# Keycloak identity and authorization

Keycloak 26.8.2 issues OIDC tokens and manages credentials, verification, recovery, consent, and provider sessions. Angular uses a same-origin Spring session with an HTTP-only cookie and CSRF protection. Spring exchanges the authorization code with PKCE, holds the authorized client in the HTTP session, and refreshes its access token server-side. Browser JavaScript receives only the application account view. A separate stateless Spring filter chain validates bearer access tokens on the delegated API.

Application membership, workspace roles, resource ownership, profile information, and every existing account ID stay in PostgreSQL. The link from Keycloak to the application is `(issuer, subject) → account_id`. The application uses its existing account lookup and workspace rules after resolving that link. A verified profile can create a new account. Linking an existing email requires a reviewed migration record. Changes to Keycloak email addresses leave existing application account links intact.

## Local development

Use `127.0.0.1` consistently in the browser and configuration. From `app/`, set the following in the ignored `.env` and export the values when running the backend locally.

```dotenv
KEYCLOAK_ENABLED=true
KEYCLOAK_ISSUER=http://127.0.0.1:8180/realms/everthread
PUBLIC_ORIGIN=http://127.0.0.1:4200
SESSION_COOKIE_SECURE=false
KEYCLOAK_DB_PASSWORD=
KEYCLOAK_ADMIN_PASSWORD=
KEYCLOAK_BROWSER_SECRET=
KEYCLOAK_SERVICE_SECRET=
```

Fill the four blank values with independently generated local secrets. Keep the usual application database and email settings. Start both Compose files with `docker compose -f compose.yaml -f compose.keycloak.yaml up -d --wait`. Start Spring and Angular as described in the [application README](../README.md). Browse to the application's Signup or Login page. Mailpit at `http://127.0.0.1:8025` receives Keycloak's verification and reset messages. The local Keycloak console is at `http://127.0.0.1:8180/admin` with bootstrap username `local-admin` by default.

The realm JSON is applied to an empty Keycloak database. An existing realm keeps its settings on restart. Apply later changes through the Keycloak Admin API or the admin console and verify the resulting configuration. Changing an environment variable alone does not update an already imported client secret or SMTP setting.

## Login theme

The [Everthread theme](themes/everthread/login) follows the app's sign-in design and inherits Keycloak's login forms. Local Compose mounts the theme automatically. A fresh realm import selects `everthread`.

For the same-host production overlay, copy the theme directory to `/opt/theeverthread/keycloak/themes/everthread` before starting or recreating Keycloak. For the dedicated host, copy it to `/opt/theeverthread-keycloak/themes/everthread` and use the updated standalone Compose file. Keep the directory readable by the container. Recreate Keycloak with the updated Compose configuration to pick up the mount.

For an existing realm, open the Keycloak Admin Console and select **Realm settings → Themes → Login theme → everthread**, then save. Open the application's login flow in a private browser window to verify the new theme. To roll back the appearance, restore the previous login theme in the same setting.

## Authentication and authorization

| Client | Grant | Permissions and restrictions |
| --- | --- | --- |
| `theeverthread-browser` | Confidential authorization code with S256 PKCE and OIDC | Exact application callback and post-logout URI. Browser requests use the application session. |
| `theeverthread-service` | Confidential client credentials | `integration:status` and the API client role `service-status` grant `GET /api/integrations/status`. Service identities have no workspace memberships. |
| `theeverthread-delegate` | Public authorization code with S256 PKCE | Exact pre-registered redirect, user consent, and optional `knowledge:read` for ticket list/detail. Spring requires a linked active account and the same workspace access as the web app. |
| `theeverthread-api` | Resource identifier | Spring accepts only Keycloak access tokens for this audience, with trusted issuer, valid signature, and current expiration. |

Implicit and password grants are disabled. Store confidential client secrets on the server or in a secret manager. Keep application API requests same-origin from Angular. Delegated clients can call the API from their server or a native process. A browser-only third-party deployment needs a separately approved origin and API CORS configuration.

For machine access, send `grant_type=client_credentials` to `$KEYCLOAK_ISSUER/protocol/openid-connect/token`, authenticating the client with HTTP Basic as `theeverthread-service`. Send the returned `access_token` in the `Authorization: Bearer …` header for `GET /api/integrations/status`. For delegation, register an exact callback, request `scope=openid knowledge:read` using authorization code with S256 PKCE, exchange the code using the verifier, and send the token and `X-Workspace-Id` to the ticket API. Provision a distinct client for each integration. Share only its required scope and audience. Use credentials and tokens without logging them.

With Keycloak enabled, `GET /api/auth/login` starts sign-in and `?signup=true` starts hosted signup. Existing password-based POST login and registration operations return `410 OIDC_REQUIRED`; browser clients should navigate to the GET endpoint. `/api/auth/me` still returns the application account envelope. `POST /api/auth/logout` still needs CSRF and returns 204, and a browser should navigate to the `X-Logout-Location` header to complete Keycloak logout. Existing invitations retain their expiry, email binding, membership checks, and workspace capacity rules. An invitee signs in or registers with the invited email before accepting.

## Production configuration

Use the [production Compose overlay](../../deploy/aws/compose.keycloak.yaml) with a separate backed-up PostgreSQL database, a TLS-protected database connection, production SMTP credentials, and a stable HTTPS Keycloak hostname. Install the realm template at `/opt/theeverthread/keycloak/everthread-realm.json`, or set `KEYCLOAK_REALM_FILE`. Install the overlay alongside the production Compose file. Configure the TLS proxy using [the example virtual host](../../deploy/aws/keycloak.nginx.conf.example). Set `KEYCLOAK_TRUSTED_PROXIES` to the trusted frontend proxy network or addresses. The example vhost exposes only the realm and static resources. Use internal operator access for Keycloak administration and remove bootstrap secrets after setup. Keep session cookies secure. The current BFF stores sessions in process, so use a single backend or configure a supported shared session store before horizontal scaling.

Before enabling the application overlay, start only the Keycloak service and verify OIDC discovery, TLS, email delivery, origin and callback settings, and administrator access. After the rehearsal and account migration, enable the overlay for deployments with `/opt/theeverthread/keycloak.enabled`. The deployment script includes it for subsequent releases. Start all application instances with the same authentication mode.

### Keycloak on a separate host

Install `deploy/aws/deploy.sh` and `deploy/aws/compose.keycloak-remote.yaml` under `/opt/theeverthread` on the application host. Set `KEYCLOAK_ORIGIN=https://auth.theeverthread.com` and the browser client secret in the app's `secrets.env`. The secret must match the browser client configured in the Keycloak realm. The remote overlay configures only the app backend.

Use the [app host env example](../../deploy/aws/secrets.env.example) as an addendum to its existing `secrets.env`. Keep the database, SMTP and bootstrap admin values in the dedicated host's [Keycloak env file](../../deploy/aws/keycloak/keycloak.env.example). Its Compose config sets the trusted proxy to the Docker bridge gateway.

On the dedicated host, install the [standalone Compose file](../../deploy/aws/keycloak/compose.yaml) and the realm JSON under `/opt/theeverthread-keycloak`. Install the [HTTP virtual host](../../deploy/aws/keycloak/nginx-http.conf) and [HTTPS virtual host](../../deploy/aws/keycloak/nginx-https.conf) under `/etc/nginx/conf.d`. Enable the HTTPS virtual host after issuing the certificate for `auth.theeverthread.com` using the ACME webroot `/var/lib/letsencrypt`. Public DNS for that hostname points to the dedicated host's Elastic IP. The Keycloak HTTP port binds to loopback and Nginx serves public HTTPS.

Verify discovery and test signup, login, verification email, password reset, and logout against the separate host before production cutover. Complete the account linking steps below. To activate this mode, create `/opt/theeverthread/keycloak.remote.enabled` and run the usual application deployment. The same-host marker `keycloak.enabled` must be absent. For rollback, remove the remote marker and redeploy the app with the base Compose configuration.

## Existing accounts and rollback

1. Rehearse on restored copies of the application database and Keycloak database. Inventory active and pending accounts. Pause new legacy registrations near cutover and resolve pending verification links before the switch. Coordinate any remaining pending accounts with support before enabling Keycloak. Keep application and Keycloak backups under the usual data retention policy.
2. Provision one Keycloak user for each active application account. Keep an operator-reviewed record of the application ID, canonical existing email, and Keycloak user ID (the OIDC subject for this realm). Confirm mailbox ownership through Keycloak before completing login. Spring's existing PBKDF2 credential format is not imported. Use Keycloak's execute-actions email with `VERIFY_EMAIL` and `UPDATE_PASSWORD` for verified recovery and password setup. Existing LinkedIn/Facebook users can use the same recovery process. If social sign-in is needed, configure the providers as realm brokers and verify their account linking in staging before allowing users to link them.
3. Save the reviewed mapping as `account-links.csv` with header `account_id,expected_email,subject_id` in a restricted operator directory. From that directory, use `psql --set=ON_ERROR_STOP=1 --set=issuer=<canonical-issuer> --file=<path-to-link-accounts.sql>` against the application database. Supply database credentials from the configured credential mechanism. The [link script](migration/link-accounts.sql) is transactional and safe to rerun with the same mappings. It rejects conflicting links and mismatched application accounts. Compare the count and IDs of active accounts to links under the target issuer before switching.
4. Switch all instances, require users to sign in again, and check an existing user's account ID, invites, workspace access, and ticket history. Verify that Keycloak-confirmed logout invalidates its browser session. Keep old credential data protected and retain the legacy mode only for the agreed rollback window. After stabilization, plan removal of the legacy credential, social-provider, and refresh-session implementation and historical data under the retention policy.
5. For rollback, remove the overlay marker and recreate the backend with the base Compose configuration and current tested images. Recreating the process clears its Keycloak sessions. Keep the application database and OIDC links because both modes share business data. Accounts created after cutover have no legacy password, so coordinate recovery for those users or restore Keycloak access after fixing the issue. Backups are for recovery operations with a separate data reconciliation plan.

## Remote MCP readiness

Keep the MCP server's HTTPS endpoint and audience distinct from the Everthread API. A future remote MCP server should publish RFC 9728 Protected Resource Metadata pointing to this issuer and advertise that metadata from its bearer challenge or canonical well-known URL. Pre-register approved MCP client callbacks with S256 PKCE. Assign purpose-specific, consented scopes. Verify JWT signature, issuer, token type, expiry, exact MCP audience, and scopes at the MCP server. Resolve a delegated subject through its application identity link if the tool acts on domain data. Use separate service authorization or an explicitly designed token exchange for downstream calls. An MCP token should never be forwarded as an API token.

The [MCP authorization specification](https://modelcontextprotocol.io/specification/2026-07-28/basic/authorization) requires RFC 8707 Resource Indicators. The [Keycloak compatibility guide](https://www.keycloak.org/securing-apps/mcp-authz-server) lists RFC 8707 and Client ID Metadata Documents as experimental on this release line. This configuration keeps these features disabled. Before enabling remote MCP for the current specification, test `resource` on authorization, exchange, and refresh, bind it to the canonical MCP URL, and confirm a token minted for either resource is rejected by the other. Begin with pre-registration. Profile CIMD or authenticated dynamic registration separately if clients need it. An audience mapper alone does not implement RFC 8707.
