-- 서비스 계정의 권한을 infrastructure 저장소 local/db/init/90_mariadb_users.sh와 같게 만든다(시험 컨테이너 전용)
CREATE USER 'admin_app'@'%' IDENTIFIED BY 'test-only';
GRANT SELECT, INSERT ON test.* TO 'admin_app'@'%';
GRANT UPDATE, DELETE, CREATE ON test.tb_optr_m TO 'admin_app'@'%';
REVOKE CREATE ON test.tb_optr_m FROM 'admin_app'@'%';
