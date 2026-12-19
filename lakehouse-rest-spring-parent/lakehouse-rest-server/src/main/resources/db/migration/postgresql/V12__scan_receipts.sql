CREATE TABLE lakehouse_scan_receipt (
    id varchar(64) PRIMARY KEY,
    scan_id varchar(64) NOT NULL,
    digest varchar(64) NOT NULL,
    FOREIGN KEY (scan_id) REFERENCES lakehouse_sensitivity_scan(id) ON DELETE CASCADE
);
CREATE INDEX ix_scan_receipt_scan ON lakehouse_scan_receipt(scan_id);
