package com.lili.rag.qa.rag;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 服装外贸领域术语同义词扩展器。
 * <p>
 * 纯词法、零 LLM 调用。对查询规划产出的每条检索语句做领域术语对齐：
 * 当语句包含某个领域术语时，生成「原句 + 同义词短语」的扩展变体，
 * 让向量检索与关键词检索都能召回以不同表述写成的同一概念文档
 * （例如「离岸价」→ 兼召回含「FOB」的文档；「针织」→ 兼召回含「钩编 / 61章」的文档）。
 * </p>
 * <p>
 * 默认开启，可通过 {@code lili.rag.synonym.expand.enabled=false} 关闭。
 * 扩展变体数量受 {@link #MAX_EXPANSIONS_PER_QUERY} 上限约束，避免检索调用膨胀。
 * </p>
 */
@Service
public class DomainSynonymExpander {

    /** 单条规划查询最多派生的同义词扩展数，防止检索调用数爆炸 */
    private static final int MAX_EXPANSIONS_PER_QUERY = 2;

    /** 领域术语 → 同义词 / 等价表述（用于召回对齐，非穷举） */
    private static final Map<String, List<String>> SYNONYMS = Map.ofEntries(
            Map.entry("针织", List.of("钩编", "针织衫", "毛衣", "61章")),
            Map.entry("钩编", List.of("针织", "61章")),
            Map.entry("梭织", List.of("机织", "梭织布", "62章")),
            Map.entry("机织", List.of("梭织", "62章")),
            Map.entry("离岸价", List.of("FOB", "装运港船上交货")),
            Map.entry("到岸价", List.of("CIF", "成本加保险费加运费")),
            Map.entry("成本加保险费加运费", List.of("CIF", "到岸价")),
            Map.entry("运费付至", List.of("CPT")),
            Map.entry("运费保险费付至", List.of("CIP")),
            Map.entry("工厂交货", List.of("EXW")),
            Map.entry("目的地交货", List.of("DAP", "DPU", "DDP")),
            Map.entry("完税后交货", List.of("DDP")),
            Map.entry("hs", List.of("海关编码", "税则号", "商品编码", "协调制度")),
            Map.entry("海关编码", List.of("HS编码", "税则号", "商品编码")),
            Map.entry("税则号", List.of("HS编码", "海关编码", "商品编码")),
            Map.entry("商品编码", List.of("HS编码", "海关编码", "税则号")),
            Map.entry("协调制度", List.of("HS", "HS编码")),
            Map.entry("归类", List.of("HS归类", "税则归类")),
            Map.entry("申报要素", List.of("报关要素")),
            Map.entry("aql", List.of("验收质量限", "验货等级", "抽检")),
            Map.entry("验收质量限", List.of("AQL", "验货等级")),
            Map.entry("验货", List.of("AQL", "抽检", "验货等级")),
            Map.entry("抽检", List.of("AQL", "验货", "抽样")),
            Map.entry("抽样", List.of("AQL", "抽检")),
            Map.entry("克重", List.of("GSM", "克重GSM", "平方米克重")),
            Map.entry("gsm", List.of("克重", "克/平方米")),
            Map.entry("成分", List.of("纤维成分", "成分含量", "面料成分")),
            Map.entry("纤维成分", List.of("成分", "成分含量")),
            Map.entry("洗唛", List.of("水洗标", "洗水标", "服装标签")),
            Map.entry("水洗标", List.of("洗唛", "洗水标")),
            Map.entry("吊牌", List.of("商标", "挂牌")),
            Map.entry("退税", List.of("出口退税", "出口退税率")),
            Map.entry("出口退税率", List.of("退税", "出口退税")),
            Map.entry("换汇成本", List.of("换汇率", "结汇成本")),
            Map.entry("报价", List.of("FOB价", "CIF价", "单价", "工价")),
            Map.entry("moq", List.of("最小起订量", "起订量", "最低订单量")),
            Map.entry("起订量", List.of("MOQ", "最小起订量")),
            Map.entry("提单", List.of("B/L", "海运提单", "正本提单")),
            Map.entry("电放", List.of("电放提单", "电报放货")),
            Map.entry("装箱单", List.of("箱单", "包装清单")),
            Map.entry("商业发票", List.of("发票", "invoice")),
            Map.entry("报关", List.of("清关", "申报", "海关申报")),
            Map.entry("清关", List.of("报关", "进口申报")),
            Map.entry("原产地证", List.of("产地证", "FORM A", "Form E", "RCEP")),
            Map.entry("form a", List.of("普惠制原产地证", "FORM A", "普惠制")),
            Map.entry("form e", List.of("中国-东盟原产地证", "Form E")),
            Map.entry("rcep", List.of("RCEP原产地证", "区域全面经济伙伴关系")),
            Map.entry("普惠制", List.of("FORM A", "普惠制原产地证")),
            Map.entry("ccpit", List.of("贸促会", "中国贸促会")),
            Map.entry("贸促会", List.of("CCPIT", "中国贸促会")),
            Map.entry("双抬头", List.of("双抬头报关", "经营单位与发货单位")),
            Map.entry("fcl", List.of("整柜", "整箱", "整箱货")),
            Map.entry("整柜", List.of("FCL", "整箱")),
            Map.entry("lcl", List.of("拼箱", "散货", "拼箱货")),
            Map.entry("拼箱", List.of("LCL", "散货")),
            Map.entry("船期", List.of("交期", "船运", "海运")),
            Map.entry("交期", List.of("船期", "交货期")),
            Map.entry("reach", List.of("REACH法规", "欧盟REACH")),
            Map.entry("cpsia", List.of("美国消费品安全", "CPSIA法规")),
            Map.entry("合规", List.of("法规合规", "目的国合规")),
            Map.entry("检测报告", List.of("成分检测", "质检报告")),
            Map.entry("偶氮", List.of("偶氮染料", "AZO")),
            Map.entry("邻苯", List.of("邻苯二甲酸盐", "Phthalates")),
            Map.entry("小部件", List.of("小零件", "儿童安全")),
            Map.entry("单证", List.of("单据", "贸易单据")),
            Map.entry("跟单", List.of("单证", "订单跟进")),
            Map.entry("商检", List.of("CIQ", "检验检疫")),
            Map.entry("印花", List.of("印刷", "丝印", "数码印花")),
            Map.entry("绣花", List.of("刺绣", "电脑绣花")),
            Map.entry("工艺", List.of("车缝", "缝制", "裁剪")),
            Map.entry("样衣", List.of("产前样", "确认样", "大货样")),
            Map.entry("大货", List.of("大货生产", "批量生产")),
            Map.entry("信用证", List.of("L/C", "跟单信用证"))
    );

    private final boolean enabled;

    public DomainSynonymExpander(@Value("${lili.rag.synonym.expand.enabled:true}") boolean enabled) {
        this.enabled = enabled;
    }

    /**
     * 对单条规划查询做同义词扩展。
     *
     * @param query 查询规划产出的一条检索语句
     * @return 原句 + 最多 {@link #MAX_EXPANSIONS_PER_QUERY} 条扩展变体；无匹配时仅返回原句
     */
    public List<String> expand(String query) {
        if (!enabled || !StringUtils.hasText(query)) {
            return List.of(query);
        }
        String lower = query.toLowerCase(Locale.ROOT);
        List<String> expansions = new ArrayList<>();
        int added = 0;
        for (Map.Entry<String, List<String>> entry : SYNONYMS.entrySet()) {
            String term = entry.getKey();
            if (containsTerm(lower, term)) {
                String aug = query + " " + String.join(" ", entry.getValue());
                if (!expansions.contains(aug)) {
                    expansions.add(aug);
                }
                if (++added >= MAX_EXPANSIONS_PER_QUERY) {
                    break;
                }
            }
        }
        if (expansions.isEmpty()) {
            return List.of(query);
        }
        List<String> result = new ArrayList<>(expansions.size() + 1);
        result.add(query);
        result.addAll(expansions);
        return result;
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
