# Publish a ticket from chat

The first supported client is a custom MCP connection in ChatGPT web. Ask ChatGPT to prepare a knowledge ticket and choose a workspace. Open the Everthread review link, confirm the destination and content, and select **Publish ticket**. The review screen returns the ticket link immediately. If you want the link in chat, ask ChatGPT to check the same submission.

## Enable the connection

1. Set `THEEVERTHREAD_MCP_ENABLED=true`, `PUBLIC_ORIGIN` to the canonical Everthread HTTPS origin, and `MCP_OAUTH_ISSUER` to a trusted OAuth issuer with HTTPS discovery. Restart the backend. The feature is off by default.
2. Configure the issuer to support authorization code with PKCE (S256) and token refresh. Use the redirect URI shown in the ChatGPT connection settings. Issue signed JWT access tokens with `aud` equal to `<PUBLIC_ORIGIN>/api/mcp`, an expiry, a subject, and the `knowledge:publish` scope. The issuer must supply `everthread_account_id` as a string containing the existing Everthread account ID. Set that claim through an administrator-controlled account mapping. Review the mapping before onboarding a user.
3. In ChatGPT, create a custom MCP connection using `<PUBLIC_ORIGIN>/api/mcp` and OAuth, then connect a pilot account. The resource metadata is served at `/.well-known/oauth-protected-resource/api/mcp`. ChatGPT discovers the issuer's token endpoint from its OAuth metadata.
4. Test a short-lived token and verify that the client can refresh the OAuth grant. On an interrupted publish, retry with the same submission ID, destination, and payload. If ChatGPT needs a new authorization grant, reconnect with the same account.

## Data and permissions

The only draft content sent to Everthread is the title, capture, Details, and suggested labels. The assistant supplies no transcript field. Omitted Details use the capture as the Details paragraph, and the preview shows what will be saved. Suggested labels are saved as manual ticket labels using existing normalization and validation.

The MCP tool prepares the draft and can report its eventual ticket link. The user's Everthread browser session submits the explicit approval. Both steps verify membership for the chosen workspace. A review link works for its author for 24 hours. The backend discards draft content on publication and clears expired content hourly. It retains the submission fingerprint and receipt so a completed retry can return the same ticket even after the draft content is removed.
