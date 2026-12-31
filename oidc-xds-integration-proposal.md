# OIDC extensions to Envoy's OAuth2 filter

## Sample configuration

The PoC keeps the existing filter name and OAuth2 configuration type. Secrets are resolved through SDS over ADS.

```yaml
http_filters:
  - name: envoy.filters.http.oauth2
    typed_config:
      "@type": type.googleapis.com/envoy.extensions.filters.http.oauth2.v3.OAuth2
      config:
        auth_type: URL_ENCODED_BODY
        credentials:
          client_id: my-app
          token_secret:
            name: groups/my-app/secrets/oidc-client-secret
            sds_config:
              ads: {}
              resource_api_version: V3
          hmac_secret:
            name: groups/my-app/secrets/oidc-cookie-secret
            sds_config:
              ads: {}
              resource_api_version: V3

        redirect_uri: https://app.example.com/oidc/callback
        redirect_path_matcher:
          path:
            exact: /oidc/callback

        auth_scopes: [openid, profile, email]
        use_refresh_token: true
        forward_bearer_token: false
        disable_id_token_set_cookie: true
        disable_access_token_set_cookie: true

        oidc:
          http_uri:
            uri: https://idp.example.com
            cluster: identity-provider
            timeout: 3s

        preauth:
          cookie_name: _oidc_preauth
          timeout: 300s

        cookie_session:
          cookie_name: _oidc_metadata
          idle_timeout: 28800s
          mappings:
            - source: ID_TOKEN
              claim: email
              header: x-auth-request-email
            - source: ACCESS_TOKEN_JWT
              claim: personId
              header: x-auth-request-user
            - source: ACCESS_TOKEN_JWT
              claim: okta_groups
              header: x-auth-request-groups

  - name: envoy.filters.http.router
    typed_config:
      "@type": type.googleapis.com/envoy.extensions.filters.http.router.v3.Router
```

## Added fields

| Field | Description |
| --- | --- |
| `auth_type: NONE` | New enum value for public clients: send the client ID without a client secret. Omit `credentials.token_secret`; PKCE still applies. |
| `oidc` | Enables provider discovery and ID-token validation, including issuer, audience, expiry, signature, and nonce checks. |
| `oidc.http_uri` | Reuses Envoy's `HttpUri`. Its `uri` is the expected issuer URL and the base for deriving the discovery URL; `cluster` and `timeout` configure the fetch. |
| `preauth` | Enables one encrypted and authenticated preauth cookie per login attempt, retaining the CSRF value, nonce, verifier, original return path, and expiry. |
| `preauth.cookie_name` | Cookie base name, defaulting to `_oidc_preauth`. The actual name is `<cookie_name>.<state>`; the random `state` is both the CSRF token and cookie identifier. |
| `preauth.timeout` | Browser-cookie lifetime and server-checked preauth expiry. Defaults to `300s`. |
| `cookie_session` | Enables a protected cookie containing selected claims and session bookkeeping, alongside Envoy's token-related cookies. |
| `cookie_session.cookie_name` | Name of the protected session metadata cookie. Defaults to `_oidc_metadata`. |
| `cookie_session.idle_timeout` | Sliding idle timeout, renewed on authenticated activity. Defaults to `28800s`; access-token expiry and refresh remain independent. |
| `cookie_session.mappings` | Claims to retain at login/refresh and use to generate upstream request headers. |
| `mappings[].source` | `ID_TOKEN` for validated ID-token claims, or `ACCESS_TOKEN_JWT` for supported JWT access-token claims returned by the provider. |
| `mappings[].claim` | Top-level claim name. |
| `mappings[].header` | Target upstream header. Replace client-supplied instances with the authenticated value. |

Mapping serialization follows the JSON value type: strings unchanged, numbers/booleans as JSON, arrays as CSV, and objects as compact JSON. Apply CSV quoting as needed. Missing/null claims and empty arrays omit the header.

Discovery metadata and JWKS are cached independently using HTTP caching rules. Explicit `authorization_endpoint` and `token_endpoint` values override discovery; omitted values are discovered. `signout_path` is optional.

## Misc: SDS and environment variables

A standard Envoy `GenericSecret` can reference an environment variable:

```yaml
name: groups/my-app/secrets/oidc-client-secret
generic_secret:
  secret:
    environment_variable: OIDC_CLIENT_SECRET
```

The sample's `credentials.token_secret` refers to this named resource. The proxy reads the value from its own process environment; Central Dogma only distributes the variable reference. The same pattern applies to `hmac_secret` and `OIDC_COOKIE_SECRET`.

While Armeria supports this, Central Dogma does not currently populate and serve `Secret` resources - SDS support requires extra work on our side.
SDS is expected to be useful for other filters and features too, so I would like to eventually add support for this.

For the initial PoC, explicit custom environment-secret fields are also an acceptable alternative if we decide to reduce scope, depending on implementation cost and review feedback.
