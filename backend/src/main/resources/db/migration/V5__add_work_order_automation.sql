ALTER TABLE app_users DROP CONSTRAINT ck_app_users_role;
ALTER TABLE app_users ADD CONSTRAINT ck_app_users_role
    CHECK (role IN ('TENANT', 'TECHNICIAN', 'ADMIN', 'AUTOMATION'));

ALTER TABLE work_orders
    ADD COLUMN external_reference VARCHAR(128),
    ADD COLUMN creation_fingerprint VARCHAR(64),
    ADD CONSTRAINT uk_work_order_creator_reference UNIQUE (created_by_user_id, external_reference),
    ADD CONSTRAINT ck_work_order_reference_pair CHECK (
        (external_reference IS NULL) = (creation_fingerprint IS NULL)
    );
