-- fic-wiki 数据库初始化：建库 + 建表，手工执行一次。
--
-- 用途：新机器 / 新环境从零铺好记忆库。应用启动时自己会跑 schema.sql 建表，
-- 但那份不含建库语句，也不方便在没装应用的环境里单独执行。
-- 本文件**不会被 Spring 自动执行** —— spring.sql.init.schema-locations 只指向 schema.sql。
--
-- 幂等：全部 if not exists，可反复执行。不含任何业务数据：
-- 人工判定如果随 content/books/<code>/_review/memory.yml 一起带过来，首次启动会自动迁入库。
--
-- 改表结构时，下面的 DDL 段要与 src/main/resources/db/schema.sql 同步改（表名统一 fw_ 前缀）。

create database if not exists `fic_wiki`
  default character set utf8mb4;

use `fic_wiki`;

-- 人物判定：keep / drop / alias
create table if not exists fw_memory_person (
  book_code varchar(64)  not null,
  name      varchar(128) not null,
  decision  varchar(16)  not null,
  alias_of  varchar(128) not null default '',
  note      varchar(255) not null default '',
  updated_at datetime not null default current_timestamp on update current_timestamp,
  primary key (book_code, name)
) engine = InnoDB default charset = utf8mb4;

-- 关系判定：confirm / reject。relation_key 是 from|to|kind 的规范化拼接
create table if not exists fw_memory_relation (
  book_code    varchar(64)  not null,
  relation_key varchar(384) not null,
  decision     varchar(16)  not null,
  note         varchar(255) not null default '',
  updated_at   datetime not null default current_timestamp on update current_timestamp,
  primary key (book_code, relation_key)
) engine = InnoDB default charset = utf8mb4;

-- 章节过目标记
create table if not exists fw_memory_chapter (
  book_code  varchar(64)  not null,
  chapter_id varchar(32)  not null,
  reviewed   tinyint(1)   not null default 0,
  note       varchar(255) not null default '',
  updated_at datetime not null default current_timestamp on update current_timestamp,
  primary key (book_code, chapter_id)
) engine = InnoDB default charset = utf8mb4;

-- 每本书的元状态：imported_at 等。与判定表同库，省得在文件里再存一份机器状态
create table if not exists fw_memory_meta (
  book_code  varchar(64)  not null,
  k          varchar(64)  not null,
  v          varchar(255) not null default '',
  updated_at datetime not null default current_timestamp on update current_timestamp,
  primary key (book_code, k)
) engine = InnoDB default charset = utf8mb4;

-- 词条主存储：正文、关系、AI 元数据都住库里，wiki/*.md 只作导入源与留档
create table if not exists fw_entity (
  book_code       varchar(64)  not null,
  entity_id       varchar(128) not null,
  type            varchar(16)  not null,
  title           varchar(255) not null,
  aliases_json    text         null,
  tags_json       text         null,
  status          varchar(16)  not null default 'draft',
  spoiler_level   int          not null default 0,
  first_appear    varchar(64)  null,
  faction         varchar(255) null,
  portrait        varchar(255) null,
  properties_json text         null,
  ai_json         text         null,
  body            mediumtext   null,
  source          varchar(16)  not null default 'import',
  created_at      datetime     not null default current_timestamp,
  updated_at      datetime     not null default current_timestamp on update current_timestamp,
  primary key (book_code, entity_id),
  key idx_fw_entity_type (book_code, type)
) engine = InnoDB default charset = utf8mb4;

-- 词条关系：整块替换，seq 保住人工排列的顺序
create table if not exists fw_entity_relation (
  book_code   varchar(64)  not null,
  entity_id   varchar(128) not null,
  seq         int          not null,
  target      varchar(128) not null,
  kind        varchar(64)  not null,
  note        varchar(255) not null default '',
  source_refs varchar(255) not null default '',
  quote       text         null,
  primary key (book_code, entity_id, seq)
) engine = InnoDB default charset = utf8mb4;

-- 覆盖层方案已废弃（改为 fw_entity 全量存储）。这两张表如果建过，确认没数据后手工清掉：
--   select count(*) from fw_entity_override;
--   select count(*) from fw_entity_relation_override;
--   drop table if exists fw_entity_override, fw_entity_relation_override;
-- 故意不写进 schema.sql：那份脚本每次启动都会执行，自动 drop 太危险。
