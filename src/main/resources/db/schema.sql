-- 记忆库表结构。由 spring.sql.init.schema-locations 在启动时执行，**必须幂等**。
--
-- 只存人工判定：词条正文、出处、AI 产物都在 content/ 里，库这一层只管「人看过之后怎么裁」。
-- 每张表都带 book_code：工作台不再是「一本书的工作台」，判定按书隔离，
-- 一本书的 drop / reject 不会串到另一本书。
--
-- 主键都是 (book_code, 业务键)，所以同一本书内 upsert 语义天然成立。

create table if not exists memory_person (
  book_code varchar(64)  not null,
  name      varchar(128) not null,
  decision  varchar(16)  not null,
  alias_of  varchar(128) not null default '',
  note      varchar(255) not null default '',
  updated_at datetime not null default current_timestamp on update current_timestamp,
  primary key (book_code, name)
) engine = InnoDB default charset = utf8mb4;

create table if not exists memory_relation (
  book_code    varchar(64)  not null,
  relation_key varchar(384) not null,
  decision     varchar(16)  not null,
  note         varchar(255) not null default '',
  updated_at   datetime not null default current_timestamp on update current_timestamp,
  primary key (book_code, relation_key)
) engine = InnoDB default charset = utf8mb4;

create table if not exists memory_chapter (
  book_code  varchar(64)  not null,
  chapter_id varchar(32)  not null,
  reviewed   tinyint(1)   not null default 0,
  note       varchar(255) not null default '',
  updated_at datetime not null default current_timestamp on update current_timestamp,
  primary key (book_code, chapter_id)
) engine = InnoDB default charset = utf8mb4;

-- 每本书的元状态：首次迁移时间等。与判定表同库，省得在文件里再存一份机器状态。
create table if not exists memory_meta (
  book_code  varchar(64)  not null,
  k          varchar(64)  not null,
  v          varchar(255) not null default '',
  updated_at datetime not null default current_timestamp on update current_timestamp,
  primary key (book_code, k)
) engine = InnoDB default charset = utf8mb4;
