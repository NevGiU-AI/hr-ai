package com.nevgiu.hrai.candidate;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Lob;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;

import java.time.Instant;
import java.time.temporal.ChronoUnit;

@Entity
@Table(name = "cv_documents", uniqueConstraints = @UniqueConstraint(
        name = "uk_cv_documents_organization_sha256", columnNames = {"organization_id", "sha256"}))
public class CvDocument {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "organization_id", nullable = false, length = 100,
            columnDefinition = "varchar(100) default 'default'")
    private String organizationId;

    @ManyToOne(fetch = FetchType.LAZY)
    private Candidate candidate;

    @Column(nullable = false)
    private String originalFilename;

    @Column(nullable = false)
    private String contentType;

    private long fileSize;

    @Column(nullable = false, length = 64)
    private String sha256;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 32)
    private CvDocumentSource source;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 32)
    private CvIngestionStatus status;

    @Lob
    private String extractedText;

    private int textLength;

    @Enumerated(EnumType.STRING)
    @Column(name = "extraction_method", nullable = false, length = 16)
    // Existing rows and normal text PDFs are native unless a completed OCR extraction says otherwise.
    private CvExtractionMethod extractionMethod = CvExtractionMethod.NATIVE;

    // Null for native extraction because PDFBox does not produce an OCR-style confidence score.
    @Column(name = "extraction_confidence")
    private Double extractionConfidence;

    @Lob
    private String ingestionError;

    private Instant importedAt = sourceTimestamp(Instant.now());

    private Instant reprocessedAt;

    @Column(name = "storage_key", unique = true, length = 160)
    private String storageKey;

    @Column(name = "stored_at")
    private Instant storedAt;

    @Column(name = "retention_until")
    private Instant retentionUntil;

    @Column(name = "legal_hold", nullable = false)
    private boolean legalHold;

    // Hold metadata records who applied the current hold without changing the original retention deadline.
    @Column(name = "legal_hold_at")
    private Instant legalHoldAt;

    @Column(name = "legal_hold_by_user_id")
    private Long legalHoldByUserId;

    public Long getId() { return id; }
    public String getOrganizationId() { return organizationId; }
    public void setOrganizationId(String organizationId) { this.organizationId = organizationId; }
    public Candidate getCandidate() { return candidate; }
    public void setCandidate(Candidate candidate) { this.candidate = candidate; }
    public String getOriginalFilename() { return originalFilename; }
    public void setOriginalFilename(String originalFilename) { this.originalFilename = originalFilename; }
    public String getContentType() { return contentType; }
    public void setContentType(String contentType) { this.contentType = contentType; }
    public long getFileSize() { return fileSize; }
    public void setFileSize(long fileSize) { this.fileSize = fileSize; }
    public String getSha256() { return sha256; }
    public void setSha256(String sha256) { this.sha256 = sha256; }
    public CvDocumentSource getSource() { return source; }
    public void setSource(CvDocumentSource source) { this.source = source; }
    public CvIngestionStatus getStatus() { return status; }
    public void setStatus(CvIngestionStatus status) { this.status = status; }
    public String getExtractedText() { return extractedText; }
    public void setExtractedText(String extractedText) { this.extractedText = extractedText; }
    public int getTextLength() { return textLength; }
    public void setTextLength(int textLength) { this.textLength = textLength; }
    public CvExtractionMethod getExtractionMethod() { return extractionMethod; }
    public void setExtractionMethod(CvExtractionMethod extractionMethod) { this.extractionMethod = extractionMethod; }
    public Double getExtractionConfidence() { return extractionConfidence; }
    public void setExtractionConfidence(Double extractionConfidence) { this.extractionConfidence = extractionConfidence; }
    public String getIngestionError() { return ingestionError; }
    public void setIngestionError(String ingestionError) { this.ingestionError = ingestionError; }
    public Instant getImportedAt() { return importedAt; }
    public void setImportedAt(Instant importedAt) { this.importedAt = sourceTimestamp(importedAt); }
    public Instant getReprocessedAt() { return reprocessedAt; }
    public void setReprocessedAt(Instant reprocessedAt) { this.reprocessedAt = sourceTimestamp(reprocessedAt); }

    private static Instant sourceTimestamp(Instant value) {
        // These timestamps are also index-version tokens. Assign PostgreSQL's microsecond precision before
        // persistence so the in-memory document and a later database reload have exactly the same token.
        return value == null ? null : value.truncatedTo(ChronoUnit.MICROS);
    }
    public String getStorageKey() { return storageKey; }
    public void setStorageKey(String storageKey) { this.storageKey = storageKey; }
    public Instant getStoredAt() { return storedAt; }
    public void setStoredAt(Instant storedAt) { this.storedAt = storedAt; }
    public Instant getRetentionUntil() { return retentionUntil; }
    public void setRetentionUntil(Instant retentionUntil) { this.retentionUntil = retentionUntil; }
    public boolean isLegalHold() { return legalHold; }
    public void setLegalHold(boolean legalHold) { this.legalHold = legalHold; }
    public Instant getLegalHoldAt() { return legalHoldAt; }
    public void setLegalHoldAt(Instant legalHoldAt) { this.legalHoldAt = legalHoldAt; }
    public Long getLegalHoldByUserId() { return legalHoldByUserId; }
    public void setLegalHoldByUserId(Long legalHoldByUserId) { this.legalHoldByUserId = legalHoldByUserId; }
}
