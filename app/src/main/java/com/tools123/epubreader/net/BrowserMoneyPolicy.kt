package com.tools123.epubreader.net

import java.text.Normalizer

internal object BrowserMoneyPolicy {
    const val refusal = "已暂停：此操作可能涉及付款、预订或账户资金，请手动核对。"
    // Public prices and budgets are information. Match actions, account data and checkout signals.
    val pattern = listOf(
        "支付|付款|付费|付钱|打钱|汇款|转账|转帐|收款|扣款|代扣|充值|提现|取款|退款|余额|账单|帐单|银行卡|信用卡|借记卡|卡号|网银|钱包|贷款|借款|还款|汇率|利率|捐款|打赏|赏金|红包|押金|定金|保证金|订金|结算|结账|买单|下单|购买|买入|卖出|帮我买|帮我卖|订购|续费|自动续订|股票|证券|理财|交易|拍卖|竞价|发票|比特币",
        """(?:amount due|total due|应付金额|應付金額|确认预订|确认预定|提交预订|立即预订|预订房间|帮我订房|book now|confirm reservation|reserve now)""",
        """\b(?:pay(?:ment|ments|ing|pal)?|checkout|billing|purchase|buy|sell|send money|funds?|bank(?:ing)?|wallet|balance|invoice|refund|deposit|withdraw(?:al)?|remit(?:tance)?|donat(?:e|ion)|loans?|cash|stocks?|trading|trade|bitcoin|crypto|cvv|cvc|iban|stripe|alipay|wechatpay)\b""",
        """(?:credit|debit)[\s_-]*card|card[\s_-]*(?:number|payment)|cc-(?:number|exp|csc|name)|place[\s_-]*order|add[\s_-]*to[\s_-]*cart|wire[\s_-]*transfer|transfer[\s_-]*(?:money|funds)|paid[\s_-]*subscription""",
        "支付|轉帳|轉賬|匯款|餘額|賬單|錢包|貸款|結帳|購買|續費|競價"
    ).joinToString("|")
    private val matcher = Regex(pattern, RegexOption.IGNORE_CASE)
    fun matches(text: String): Boolean = matcher.containsMatchIn(Normalizer.normalize(text, Normalizer.Form.NFKC))
}
