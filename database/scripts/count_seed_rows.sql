SELECT 'system_config' AS t, count(*) AS n FROM system_config
UNION ALL SELECT 'role', count(*) FROM role
UNION ALL SELECT 'permission', count(*) FROM permission
UNION ALL SELECT 'role_permission', count(*) FROM role_permission
UNION ALL SELECT 'provider', count(*) FROM model_provider
UNION ALL SELECT 'model_definition', count(*) FROM model_definition;
