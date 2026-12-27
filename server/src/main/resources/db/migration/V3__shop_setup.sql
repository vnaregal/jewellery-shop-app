-- Rows that can be changed have a version, so that two people cannot overwrite each other (LLD 3.1).
ALTER TABLE carat ADD version int NOT NULL DEFAULT 0;
ALTER TABLE plan ADD version int NOT NULL DEFAULT 0;
