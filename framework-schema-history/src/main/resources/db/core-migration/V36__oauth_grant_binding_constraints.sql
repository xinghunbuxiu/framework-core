-- Enforce that OAuth child credentials belong to the same client,
-- HUMAN subject/session and resource as their parent grant.
-- The original single-column foreign keys remain useful for direct lookup;
-- these composite constraints close cross-client/cross-session association gaps.

ALTER TABLE fw_auth_oauth_grant
    ADD CONSTRAINT uq_fw_auth_oauth_grant_identity_resource
      UNIQUE (id, client_id, human_node_id, human_session_id, resource_uri);

ALTER TABLE fw_auth_oauth_grant
    ADD CONSTRAINT uq_fw_auth_oauth_grant_client_resource
      UNIQUE (id, client_id, resource_uri);

ALTER TABLE fw_auth_oauth_grant
    ADD CONSTRAINT uq_fw_auth_oauth_grant_identity
      UNIQUE (id, client_id, human_node_id, human_session_id);

ALTER TABLE fw_auth_oauth_authorization_code
    ADD CONSTRAINT fk_fw_auth_oauth_code_grant_binding
      FOREIGN KEY (grant_id, client_id, resource_uri)
      REFERENCES fw_auth_oauth_grant (id, client_id, resource_uri);

ALTER TABLE fw_auth_oauth_access_token
    ADD CONSTRAINT fk_fw_auth_oauth_access_grant_binding
      FOREIGN KEY (grant_id, client_id, human_node_id, human_session_id, resource_uri)
      REFERENCES fw_auth_oauth_grant (id, client_id, human_node_id, human_session_id, resource_uri);

ALTER TABLE fw_auth_oauth_refresh_token
    ADD CONSTRAINT fk_fw_auth_oauth_refresh_grant_binding
      FOREIGN KEY (grant_id, client_id, human_node_id, human_session_id)
      REFERENCES fw_auth_oauth_grant (id, client_id, human_node_id, human_session_id);
