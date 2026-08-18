package com.lili.rag.assistant.support;

import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Detects requests for capabilities the current models do not support
 * (image generation, video generation, audio/music generation, 3D models,
 * digital humans, etc.) and short-circuits them with a fixed reply instead of
 * calling the model.
 *
 * <p>The knowledge-base Q&amp;A system natively renders text diagrams
 * (flowcharts, architecture diagrams, sequence diagrams, gantt, mind maps...),
 * so those words are explicitly excluded from the interception.</p>
 */
@Component
public class UnsupportedCapabilityGuard {

    /** Fixed reply returned for unsupported generation requests. */
    public static final String DEFAULT_REPLY =
            "暂不支持此功能哦，若有需要联系总经办管总，请他为数管部小陈充值！！！";

    /** High-signal phrases that almost always mean an unsupported capability. */
    private static final List<String> HIGH_SIGNAL = List.of(
            "文生图", "图生图", "文生视频", "图生视频", "文生音频", "文字转视频", "文字转语音",
            "图片转视频", "图片转动漫", "图片转动漫", "图片转卡通", "照片转漫画",
            "照片转动漫", "照片转动漫", "照片转卡通", "照片转视频", "图转视频", "视频转图片",
            "转动漫", "转卡通", "转动漫", "转3d", "转三维", "转成动漫", "转成动画",
            "转成卡通", "转成视频", "转成图片", "转成照片", "转成音乐", "转成歌曲",
            "转成语音", "转成音频", "转成声音", "转成gif", "转成3d", "转成三维",
            "语音合成", "ai绘画",
            "ai作图", "ai生图", "ai视频", "ai生成图片", "ai生成视频", "ai生成音频",
            "生成图片", "生成照片", "生成视频", "生成音频", "生成语音", "生成音乐",
            "生成歌曲", "生成海报", "生成头像", "生成壁纸", "生成表情包", "生成插画",
            "生成漫画", "生成动画", "生成短片", "生成数字人", "制作视频", "制作海报",
            "制作头像", "制作表情包", "制作动画", "剪辑视频", "数字人", "虚拟主播",
            "生成3d", "生成三维模型", "3d建模", "语音克隆", "声音克隆",
            // drawing verbs are unambiguous image-generation requests
            "帮我画", "给我画", "帮忙画", "画一张", "画一幅", "画个", "画一个", "画一段",
            "帮我剪辑", "帮我配音", "帮我克隆", "帮我写首歌");

    /** Generation verb + optional qualifier + media target. */
    private static final Pattern GENERATION_PATTERN = Pattern.compile(
            "(生成|制作|创建|画|绘制|设计|创作|剪辑|合成|配音|克隆|做|变|转|写)" +
                    "(成|一个|一张|一段|一首|一幅|一条|个|张|段|首|幅|条|点|下)?" +
                    "(图片|图像|照片|海报|logo|头像|壁纸|漫画|插画|表情包|贴纸|视频|短片|动画|" +
                    "短视频|宣传片|微电影|mv|音乐|歌曲|音频|语音|声音|配音|铃声|旁白|" +
                    "3d|三维模型|数字人|图)",
            Pattern.CASE_INSENSITIVE);

    /** Text diagrams natively supported by the knowledge-base system. */
    private static final List<String> SUPPORTED_DIAGRAM_WORDS = List.of(
            "图表", "流程图", "架构图", "时序图", "甘特图", "思维导图", "数据图", "统计图",
            "类图", "用例图", "er图", "脑图", "状态图", "部署图", "泳道图");

    /**
     * Returns {@code true} when the request asks for a capability the current
     * models cannot provide (image/video/audio generation etc.).
     */
    public boolean isUnsupportedRequest(String text) {
        if (text == null || text.isBlank()) {
            return false;
        }
        String normalized = text.toLowerCase(Locale.ROOT);
        if (SUPPORTED_DIAGRAM_WORDS.stream().anyMatch(normalized::contains)) {
            return false;
        }
        if (HIGH_SIGNAL.stream().anyMatch(normalized::contains)) {
            return true;
        }
        return GENERATION_PATTERN.matcher(normalized).find();
    }
}
