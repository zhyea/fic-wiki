-- 记忆库表结构。由 spring.sql.init.schema-locations 在启动时执行，**必须幂等**。
--
-- 两类东西同库：
--   1. 人工判定（fw_memory_*）：drop / reject / alias 这些「人看过之后怎么裁」；
--   2. 词条本体（fw_entity / fw_entity_relation）：正文、关系、AI 元数据都住这里，
--      content/books/<code>/wiki/*.md 只是导入源与留档快照。
-- 每张表都带 book_code：工作台不再是「一本书的工作台」，数据按书隔离，
-- 一本书的判定与词条不会串到另一本书。
--
-- 主键都是 (book_code, 业务键)，所以同一本书内 upsert 语义天然成立。
-- 表名统一 fw_ 前缀（项目级命名规范）。

create table if not exists fw_memory_person (
  book_code varchar(64)  not null,
  name      varchar(128) not null,
  decision  varchar(16)  not null,
  alias_of  varchar(128) not null default '',
  note      varchar(255) not null default '',
  updated_at datetime not null default current_timestamp on update current_timestamp,
  primary key (book_code, name)
) engine = InnoDB default charset = utf8mb4;

create table if not exists fw_memory_relation (
  book_code    varchar(64)  not null,
  relation_key varchar(384) not null,
  decision     varchar(16)  not null,
  note         varchar(255) not null default '',
  updated_at   datetime not null default current_timestamp on update current_timestamp,
  primary key (book_code, relation_key)
) engine = InnoDB default charset = utf8mb4;

create table if not exists fw_memory_chapter (
  book_code  varchar(64)  not null,
  chapter_id varchar(32)  not null,
  reviewed   tinyint(1)   not null default 0,
  note       varchar(255) not null default '',
  updated_at datetime not null default current_timestamp on update current_timestamp,
  primary key (book_code, chapter_id)
) engine = InnoDB default charset = utf8mb4;

-- 每本书的元状态：首次迁移时间等。与判定表同库，省得在文件里再存一份机器状态。
create table if not exists fw_memory_meta (
  book_code  varchar(64)  not null,
  k          varchar(64)  not null,
  v          varchar(255) not null default '',
  updated_at datetime not null default current_timestamp on update current_timestamp,
  primary key (book_code, k)
) engine = InnoDB default charset = utf8mb4;

-- 词条主存储。
--
-- 词条**住在库里**，不再住 .md：wiki/<type>/<id>.md 只作为一次性导入源（entity-import）与
-- 留档快照，运行期（studio / check / build）不再读它。所以这里是全字段，不是覆盖层。
--
-- source 记「这一行最后被谁写过」：import（从 md 迁入）/ merge（AI 抽取产出）/ edit（人工在
-- studio 改过）。人改过的词条在 AI 重抽时必须能被认出来，否则重跑 merge 会把人写的东西冲掉 ——
-- 这就是原来那张覆盖层表想解决的问题，现在收进同一行的字段里。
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

-- 词条关系：整块替换，不走逐条 diff。seq 保住人工排列的顺序。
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
