package tn.supcom.eburseal.template;

import jakarta.persistence.Basic;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;

/** An institution's diploma template (deploy/db/templates.sql). One per institution, replaced in place. */
@Entity
@Table(name = "diploma_template")
public class TemplateRecord {

    @Id
    @Column(name = "institution_id", nullable = false, updatable = false, length = 40)
    private String institutionId;

    /** Lossless PNG at 300 dpi: loaded only when a page is composed, not to list or read the layout. */
    @Basic(fetch = FetchType.LAZY)
    @Column(name = "background", nullable = false)
    private byte[] background;

    @Column(name = "background_sha256", nullable = false)
    private byte[] backgroundSha256;

    @Column(name = "width", nullable = false)
    private int width;

    @Column(name = "height", nullable = false)
    private int height;

    @Column(name = "layout", nullable = false, length = 4096)
    private String layout;

    @Column(name = "updated_by", nullable = false, length = 64)
    private String updatedBy;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected TemplateRecord() {
    }

    TemplateRecord(String institutionId, byte[] background, byte[] sha256, int width, int height, String layout,
                   String updatedBy, Instant updatedAt) {
        this.institutionId = institutionId;
        replaceBackground(background, sha256, width, height, updatedBy, updatedAt);
        this.layout = layout;
    }

    void replaceBackground(byte[] png, byte[] sha256, int newWidth, int newHeight, String by, Instant at) {
        this.background = png.clone();
        this.backgroundSha256 = sha256.clone();
        this.width = newWidth;
        this.height = newHeight;
        this.updatedBy = by;
        this.updatedAt = at;
    }

    void replaceLayout(String json, String by, Instant at) {
        this.layout = json;
        this.updatedBy = by;
        this.updatedAt = at;
    }

    public String institutionId() {
        return institutionId;
    }

    byte[] background() {
        return background.clone();
    }

    byte[] backgroundSha256() {
        return backgroundSha256.clone();
    }

    public int width() {
        return width;
    }

    public int height() {
        return height;
    }

    public String layout() {
        return layout;
    }

    public Instant updatedAt() {
        return updatedAt;
    }
}
