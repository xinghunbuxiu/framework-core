-- 仅用于全新预上线库 framework_core_preprod。
-- 这是破坏性脚本：执行前必须确认当前连接的数据库就是 framework_core_preprod。
-- 不要在共享 sass_platform 或任何现有业务数据库上执行。
-- 表结构不在此复制；Framework Core 启动时由 Flyway migrations 创建。

DO $$
BEGIN
    IF current_database() <> 'framework_core_preprod' THEN
        RAISE EXCEPTION 'Refusing to reset database %. Expected framework_core_preprod.', current_database();
    END IF;
END $$;

DROP SCHEMA IF EXISTS public CASCADE;
CREATE SCHEMA public;
GRANT USAGE, CREATE ON SCHEMA public TO PUBLIC;
