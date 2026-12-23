-- F-ADM-07. 재반환 요청은 운영자만 기록한다. 위반 행이 있으면 적용을 중단한다.
ALTER TABLE tb_adt_log_l
  ADD CONSTRAINT ck_adt_log_return_rtry_optr CHECK (act_cd <> 'RETURN_RETRY_REQUESTED' OR actr_type_cd = 'OPERATOR');
