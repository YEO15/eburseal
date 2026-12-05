package tn.supcom.eburseal.template;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;

/** One change of a template (deploy/db/templates.sql, append-only): never updated nor deleted. */
@Entity
@Table(name = "template_version")
public class TemplateVersion {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "id", updatable = false)
    private Long id;

    @Column(name = "institution_id", nullable = false, updatable = false, length = 40)
    private String institutionId;

    @Column(name = "change", nullable = false, updatable = false, length = 10)
    private String change;

    @Column(name = "background_sha256", nullable = false, updatable = false)
    private byte[] backgroundSha256;

    @Column(name = "layout", nullable = false, updatable = false, length = 4096)
    private String layout;

    @Column(name = "changed_by", nullable = false, updatable = false, length = 64)
    private String changedBy;

    @Column(name = "changed_at", nullable = false, updatable = false)
    private Instant changedAt;

    protected TemplateVersion() {
    }

    TemplateVersion(TemplateRecord template, String change, String by, Instant at) {
        this.institutionId = template.institutionId();
        this.change = change;
        this.backgroundSha256 = template.backgroundSha256();
        this.layout = template.layout();
        this.changedBy = by;
        this.changedAt = at;
    }
}
