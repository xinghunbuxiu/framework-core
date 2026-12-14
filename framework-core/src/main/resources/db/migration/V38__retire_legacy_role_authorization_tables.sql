-- Development schema convergence: authorization membership and grants now live in fw_node_relation.
-- Legacy role tables and their one-time migration ledger are intentionally retired.
-- Existing development databases may be rebuilt; this migration does not preserve legacy permission rows.
DROP TABLE IF EXISTS fw_auth_legacy_authorization_migration;
DROP TABLE IF EXISTS fw_auth_role_permission;
DROP TABLE IF EXISTS fw_auth_role_membership;
