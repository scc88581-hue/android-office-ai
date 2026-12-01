package com.tools123.epubreader.net

import org.junit.Assert.*
import org.junit.Test

class BrowserMoneyPolicyTest {
    @Test fun blocksFinancialRequestsAndIndirectPageSignals() {
        for (signal in listOf("帮我转账", "查一下余额", "充值会员", "Amount due: ＄１２", "cc-number", "/checkout", "place_order", "cardNumber")) {
            assertTrue(signal, BrowserMoneyPolicy.matches(signal))
        }
    }

    @Test fun ordinarySearchAndFormCanProceed() {
        for (text in listOf("Reserve Moby Dick", "Search catalog", "Reader name", "Submit reservation", "找酒店，预算每晚500元，按价格排序", "Hotel price under USD 150", "Compare room rates")) {
            assertFalse(text, BrowserMoneyPolicy.matches(text))
        }
    }
}
