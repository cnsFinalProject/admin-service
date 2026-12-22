-- F-ADM-07. 기존 감사 이력은 보존하며 위반 행이 있으면 적용을 중단한다.
ALTER TABLE tb_adt_log_l
  ADD CONSTRAINT ck_adt_log_user CHECK (actr_type_cd <> 'USER' OR actr_sn IS NOT NULL),
  ADD CONSTRAINT ck_adt_log_return_rtry_rsn CHECK (act_cd <> 'RETURN_RETRY_REQUESTED' OR (rsn_cn IS NOT NULL AND rsn_cn REGEXP '[^[:space:]]'));
