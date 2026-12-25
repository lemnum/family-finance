package io.github.lemnum.finance.application.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.LinkedHashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;

class RecordDraftTest {

    @Test
    void columnLayoutMatchesContentValues() {
        assertThat(RecordDraft.COLUMNS).hasSize(42);
        assertThat(RecordDraft.COLUMNS).doesNotHaveDuplicates();
        RecordDraft draft = new RecordDraft();
        assertThat(draft.contentValues()).hasSize(RecordDraft.COLUMNS.length);
        Map<String, Object> row = draft.toRow();
        assertThat(row.keySet()).containsExactly(RecordDraft.COLUMNS);
        assertThat(draft.recordRole).isEqualTo("normal");
        assertThat(draft.tagSnapshotsJson).isEqualTo("[]");
        assertThat(draft.amount).isZero();
    }

    @Test
    void toRowAndFromRowRoundTripAllFields() {
        RecordDraft d = new RecordDraft();
        d.id = "r1";
        d.ledgerId = "l1";
        d.businessType = "expense";
        d.recordRole = "correction";
        d.logicalRecordId = "lg1";
        d.operationId = "op1";
        d.reversalOf = "old1";
        d.refundOf = null;
        d.actorUserId = "u1";
        d.actorNameSnapshot = "小明";
        d.ownerUserId = "u2";
        d.ownerNameSnapshot = "小红";
        d.categoryId = "c1";
        d.categoryNameSnapshot = "餐饮";
        d.categoryPathSnapshot = "餐饮/三餐";
        d.tagSnapshotsJson = "[{\"id\":\"t1\"}]";
        d.fromAccountId = "a1";
        d.fromAccountNameSnapshot = "储蓄卡";
        d.fromAccountTailSnapshot = "1234";
        d.toAccountId = "a2";
        d.toAccountNameSnapshot = "现金";
        d.toAccountTailSnapshot = null;
        d.assetId = "as1";
        d.assetNameSnapshot = "理财";
        d.liabilityId = "li1";
        d.liabilityNameSnapshot = "房贷";
        d.transferKind = null;
        d.openingKind = null;
        d.amount = 15000L;
        d.principalAmount = 10000L;
        d.interestAmount = 5000L;
        d.businessDate = "2026-12-25";
        d.createdAt = 1798128000000L;
        d.remarkSnapshot = "午饭";
        d.units = 3L;
        d.planId = "p1";
        d.planDirection = "expense";
        d.occurrenceNo = 2L;
        d.periodNo = 3L;
        d.specialFlag = "investment_loss";
        d.splitGroup = "g1";
        d.attachmentHash = "hash";

        Map<String, Object> row = new LinkedHashMap<>(d.toRow());
        RecordDraft copy = RecordDraft.fromRow(row);

        assertThat(copy.id).isEqualTo("r1");
        assertThat(copy.businessType).isEqualTo("expense");
        assertThat(copy.recordRole).isEqualTo("correction");
        assertThat(copy.amount).isEqualTo(15000L);
        assertThat(copy.principalAmount).isEqualTo(10000L);
        assertThat(copy.interestAmount).isEqualTo(5000L);
        assertThat(copy.businessDate).isEqualTo("2026-12-25");
        assertThat(copy.createdAt).isEqualTo(1798128000000L);
        assertThat(copy.units).isEqualTo(3L);
        assertThat(copy.occurrenceNo).isEqualTo(2L);
        assertThat(copy.periodNo).isEqualTo(3L);
        assertThat(copy.toAccountTailSnapshot).isNull();
        assertThat(copy.remarkSnapshot).isEqualTo("午饭");
        assertThat(copy.specialFlag).isEqualTo("investment_loss");
        assertThat(copy.attachmentHash).isEqualTo("hash");
        assertThat(copy.contentValues()).containsExactly(d.contentValues());
    }

    @Test
    void fromEmptyRowFallsBackToDefaults() {
        RecordDraft copy = RecordDraft.fromRow(new LinkedHashMap<>());
        assertThat(copy.id).isNull();
        assertThat(copy.amount).isZero();
        assertThat(copy.createdAt).isZero();
        assertThat(copy.recordRole).isNull();
        assertThat(copy.principalAmount).isNull();
        assertThat(copy.units).isNull();
    }
}
