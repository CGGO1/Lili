package com.lili.rag.qa.support;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.util.Locale;
import java.util.Set;

/**
 * 领域路由器：判断问题是否属于「服装外贸进出口制造业」领域。
 * <p>
 * 用于让 CRAG（检索相关性评分）与 Self-RAG（答案支撑自检）仅在专业问题上生效，
 * 通用问题（写邮件、解释概念、编程等）跳过，避免误伤或误改正常回答。
 * 采用词典路由（零 LLM 调用、低延迟、可解释），命中任一领域关键词即判定为专业问题。
 * </p>
 * <p>
 * 可通过 {@code lili.qa.domain.route.enabled=false} 关闭——关闭后所有问题都不走专业增强分支。
 * </p>
 */
@Service
public class DomainRouter {

    private static final Set<String> KEYWORDS = Set.of(
            "hs", "海关编码", "税则号", "商品编码", "协调制度", "归类", "申报要素",
            "incoterms", "贸易术语", "fob", "cif", "cfr", "cip", "cpt", "dap", "dpu", "ddp", "exw", "fas", "fca",
            "离岸价", "到岸价", "运费", "保险",
            "aql", "验收质量限", "验货", "抽检", "抽样",
            "针织", "钩编", "梭织", "机织", "针织衫", "毛衣", "衬衫", "服装", "成衣", "面料", "织物",
            "克重", "gsm", "成分", "纤维", "洗唛", "水洗标", "吊牌", "标签",
            "退税", "出口退税率", "换汇成本", "报价", "工价", "单价", "fob价", "cif价",
            "moq", "起订量", "最小订单", "信用证", "l/c", "提单", "b/l", "电放", "装箱单", "发票",
            "报关", "清关", "原产地证", "form a", "form e", "rcep", "普惠制", "ccpit", "贸促会", "双抬头",
            "fcl", "lcl", "整柜", "拼箱", "船期", "交期", "船运", "海运", "空运", "目的港", "装运港",
            "reach", "cpsia", "合规", "法规", "检测报告", "偶氮", "邻苯", "小部件", "ce",
            "单证", "跟单", "商检", "印花", "绣花", "工艺", "车缝", "缝制", "裁剪", "样衣", "大货"
    );

    private final boolean enabled;

    public DomainRouter(@Value("${lili.qa.domain.route.enabled:true}") boolean enabled) {
        this.enabled = enabled;
    }

    /** 是否为服装外贸领域问题。 */
    public boolean isApparelTradeDomain(String question) {
        if (!enabled || !StringUtils.hasText(question)) {
            return false;
        }
        String q = question.toLowerCase(Locale.ROOT);
        for (String k : KEYWORDS) {
            if (containsTerm(q, k)) {
                return true;
            }
        }
        return false;
    }

    /**
     * 含边界检查的子串匹配，避免过短英文词（如 hs）误命中 this / charts 等。
     * 长度 ≤3 的纯字母词要求前后不为字母；中文词直接子串匹配即可。
     */
    private boolean containsTerm(String lowerText, String term) {
        String lowerTerm = term.toLowerCase(Locale.ROOT);
        int idx = lowerText.indexOf(lowerTerm);
        if (idx < 0) {
            return false;
        }
        if (lowerTerm.matches("[a-z]{1,3}")) {
            boolean beforeOk = idx == 0 || !Character.isLetter(lowerText.charAt(idx - 1));
            boolean afterOk = idx + lowerTerm.length() >= lowerText.length()
                    || !Character.isLetter(lowerText.charAt(idx + lowerTerm.length()));
            return beforeOk && afterOk;
        }
        return true;
    }
}
