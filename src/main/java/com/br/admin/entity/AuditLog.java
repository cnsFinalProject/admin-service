package com.br.admin.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.HexFormat;
import lombok.AccessLevel;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.Immutable;

/**
 * 운영자의 활동 기록(F-ADM-07, NFR-05). 추가만 하고 고치거나 지우지 않는다.
 * 줄마다 바로 앞 줄의 해시를 이어 붙여, 중간 줄을 고치거나 지우면 해시가 맞지 않는다.
 */
@Entity
@Immutable
@Table(name = "tb_adt_log_l")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class AuditLog {

    /** 첫 기록의 앞 해시 */
    public static final String FIRST_PREVIOUS_HASH = "0".repeat(64);

    private static final String ACTOR_TYPE = "OPERATOR";

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "sn")
    private Long id;

    @Column(name = "bfr_hash", nullable = false, length = 64)
    private String previousHash;

    @Column(name = "artcl_hash", nullable = false, length = 64)
    private String hash;

    @Column(name = "actr_type_cd", nullable = false, length = 10)
    private String actorType;

    @Column(name = "optr_sn", nullable = false)
    private Long operatorId;

    @Enumerated(EnumType.STRING)
    @Column(name = "act_cd", nullable = false, length = 50)
    private AuditAction action;

    @Enumerated(EnumType.STRING)
    @Column(name = "trgt_type_cd", nullable = false, length = 30)
    private AuditTargetType targetType;

    @Column(name = "trgt_id", nullable = false, length = 40)
    private String targetId;

    /** JSON 글자 그대로. 해시에 들어가므로 다시 만들지 않는다. */
    @Column(name = "dtl_cn")
    private String detail;

    @Column(name = "rsn_cn", length = 200)
    private String reason;

    @Column(name = "frst_rgtr_id", nullable = false, length = 50)
    private String createdBy;

    @Column(name = "crt_dt", nullable = false)
    private Instant createdAt;

    @Column(name = "last_mdfr_id", nullable = false, length = 50)
    private String modifiedBy;

    @Builder
    private AuditLog(String previousHash, long operatorId, AuditAction action, String targetId,
                     String detail, String reason, Instant createdAt) {
        this.previousHash = previousHash;
        this.actorType = ACTOR_TYPE;
        this.operatorId = operatorId;
        this.action = action;
        this.targetType = action.getTargetType();
        this.targetId = targetId;
        this.detail = detail;
        this.reason = reason;
        // admin은 공통 열을 자동으로 채우지 않아 직접 넣는다
        this.createdBy = "OPTR:" + operatorId;
        this.modifiedBy = this.createdBy;
        // DB가 밀리초까지만 저장하므로, 다시 읽어 계산해도 해시가 같게 맞춘다
        this.createdAt = createdAt.truncatedTo(ChronoUnit.MILLIS);
        this.hash = calculateHash();
    }

    /**
     * 저장된 값으로 해시를 다시 계산한다. 순서와 형식을 바꾸면 이미 저장한 기록과 맞지 않게 된다.
     * 값마다 「글자 수:값」으로 이어, 칸의 경계가 달라도 같은 글이 되지 않게 한다. 빈 칸(null)은 「-」다.
     * 시각은 UTC 1970년부터의 밀리초다.
     *
     * <p>TODO(결정필요): 해시에 넣는 값과 순서. 명세와 DB 정의에 없어 지금은 가안이고, 기록이 쌓이기 전에 확정해야 한다.
     * 일련번호(sn), 최종수정자(last_mdfr_id), 수정일시(mdfcn_dt)는 넣지 않아 그 칸만 고친 것은 해시로 드러나지 않는다.
     * 일련번호는 저장해야 알 수 있고, 수정 칸은 고치지 않는 표라 뜻이 없다. 늘 비우는 회원 번호(actr_sn)도 넣지 않는다.
     */
    public String calculateHash() {
        StringBuilder text = new StringBuilder();
        for (Object value : new Object[] {
            previousHash, actorType, operatorId, action, targetType, targetId,
            detail, reason, createdBy, createdAt.toEpochMilli()
        }) {
            if (value == null) {
                text.append('-');
            } else {
                String string = value.toString();
                text.append(string.length()).append(':').append(string);
            }
        }
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(text.toString().getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256을 쓸 수 없습니다.", e);
        }
    }
}
