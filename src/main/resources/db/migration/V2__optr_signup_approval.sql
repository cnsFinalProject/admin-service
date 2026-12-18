-- 바로바로 admin_db V2 (2026-12-18) · 운영자 가입 · 승인
-- 관리자 웹에서 운영자가 가입하면 승인 대기(PENDING)가 되고, 기존 운영자가 승인해야 쓸 수 있다.
-- 가입하면 역할은 가장 낮은 VIEWER로 두고 승인하는 운영자가 바꾼다. 누가 언제 승인 · 거절했는지 남긴다.
-- 첫 운영자는 초기 SQL로 넣으며, 승인자 없이 승인 시각만 채운 ACTIVE로 둔다.
-- 거절(REJECTED)은 늘 다른 운영자가 하므로 누가 거절했는지(aprv_optr_sn)가 꼭 있어야 한다.
ALTER TABLE tb_optr_m
  MODIFY COLUMN role_cd VARCHAR(20) NOT NULL DEFAULT 'VIEWER' COMMENT '역할코드',
  MODIFY COLUMN stts_cd VARCHAR(20) NOT NULL DEFAULT 'PENDING' COMMENT '상태코드',
  ADD COLUMN aprv_optr_sn BIGINT NULL COMMENT '승인운영자일련번호' AFTER stts_cd,
  ADD COLUMN aprv_dt DATETIME(3) NULL COMMENT '승인일시' AFTER aprv_optr_sn;

-- 이미 있는 운영자(V1 때 바로 ACTIVE로 넣은 줄)는 등록 시각을 승인 시각으로 본다
UPDATE tb_optr_m SET aprv_dt = crt_dt WHERE aprv_dt IS NULL;

ALTER TABLE tb_optr_m
  DROP CONSTRAINT ck_optr_stts_cd,
  ADD CONSTRAINT ck_optr_stts_cd CHECK (stts_cd IN ('PENDING', 'ACTIVE', 'REJECTED', 'DISABLED')),
  ADD CONSTRAINT ck_optr_aprv CHECK ((stts_cd = 'PENDING' AND aprv_optr_sn IS NULL AND aprv_dt IS NULL) OR (stts_cd IN ('ACTIVE', 'DISABLED') AND aprv_dt IS NOT NULL) OR (stts_cd = 'REJECTED' AND aprv_optr_sn IS NOT NULL AND aprv_dt IS NOT NULL)),
  ADD CONSTRAINT fk_optr_aprv_optr_sn FOREIGN KEY (aprv_optr_sn) REFERENCES tb_optr_m (sn);
