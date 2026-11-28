package com.eta.autoledger.data

import org.junit.Assert.assertEquals
import org.junit.Test

class PublicExportStoreTest {
    @Test
    fun `重名导出文件自动增加序号`() {
        assertEquals(
            "账单_20261128_120000.csv",
            PublicExportStore.candidateName("账单_20261128_120000", "csv", 0),
        )
        assertEquals(
            "账单_20261128_120000_3.csv",
            PublicExportStore.candidateName("账单_20261128_120000", "csv", 3),
        )
    }
}
