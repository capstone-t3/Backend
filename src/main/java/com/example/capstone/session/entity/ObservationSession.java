package com.example.capstone.session.entity;

import com.example.capstone.child.entity.Child;
import jakarta.persistence.*;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.Instant;

@Entity
@Table(name = "observation_sessions")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class ObservationSession {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "child_id", nullable = false)
    private Child child;

    @Column(nullable = false, updatable = false)
    private Instant startedAt;

    private Instant endedAt;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private SessionStatus status;

    public static ObservationSession start(Child child) {
        ObservationSession session = new ObservationSession();
        session.child = child;
        session.startedAt = Instant.now();
        session.status = SessionStatus.OBSERVING;
        return session;
    }

    public void end() {
        if (this.status == SessionStatus.COMPLETED) {
            return;
        }

        if (this.status != SessionStatus.OBSERVING) {
            throw new IllegalStateException(
                    "관찰 중인 세션만 종료할 수 있습니다."
            );
        }

        this.endedAt = Instant.now();
        this.status = SessionStatus.COMPLETED;
    }

}