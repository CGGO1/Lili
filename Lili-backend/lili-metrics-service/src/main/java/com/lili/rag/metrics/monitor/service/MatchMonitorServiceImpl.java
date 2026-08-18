package com.lili.rag.metrics.monitor.service;

import com.lili.rag.metrics.mapper.MatchUsageRecordMapper;
import com.lili.rag.metrics.monitor.model.vo.MatchLevelStatVO;
import com.lili.rag.metrics.monitor.model.vo.MatchLowMatchVO;
import com.lili.rag.metrics.monitor.model.vo.MatchMonitorVO;
import com.lili.rag.metrics.monitor.model.vo.MatchScoreBucketVO;
import com.lili.rag.metrics.monitor.model.vo.MatchSummaryVO;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 检索匹配度监控聚合实现。
 */
@Service
@Slf4j
public class MatchMonitorServiceImpl implements MatchMonitorService {

    private final MatchUsageRecordMapper matchUsageRecordMapper;

    public MatchMonitorServiceImpl(MatchUsageRecordMapper matchUsageRecordMapper) {
        this.matchUsageRecordMapper = matchUsageRecordMapper;
    }

    @Override
    public MatchMonitorVO getMatchMonitor(int days) {
        int window = days > 0 ? days : 7;
        LocalDateTime since = LocalDateTime.now().minusDays(window);

        MatchSummaryVO summary = matchUsageRecordMapper.selectMatchSummary(since);
        List<MatchLevelStatVO> levels = matchUsageRecordMapper.selectEvidenceLevelStats(since);
        MatchScoreBucketVO buckets = matchUsageRecordMapper.selectMatchScoreBuckets(since);
        List<MatchLowMatchVO> low = matchUsageRecordMapper.selectRecentLowMatch(since, 20);

        long total = zeroIfNull(summary.getTotalRetrievals());
        long hit = zeroIfNull(summary.getRecallHitCount());
        double recallRate = total > 0 ? Math.round(hit * 1000.0 / total) / 10.0 : 0.0;

        Map<String, Long> levelDist = new LinkedHashMap<>();
        levelDist.put("NONE", 0L);
        levelDist.put("WEAK", 0L);
        levelDist.put("PARTIAL", 0L);
        levelDist.put("SUFFICIENT", 0L);
        for (MatchLevelStatVO l : levels) {
            if (l.getEvidenceLevel() != null) {
                levelDist.put(l.getEvidenceLevel(), zeroIfNull(l.getCount()));
            }
        }

        Map<String, Long> sourceDist = new LinkedHashMap<>();
        sourceDist.put("BOTH", zeroIfNull(summary.getTotalBothSource()));
        sourceDist.put("VECTOR", zeroIfNull(summary.getTotalVectorSource()));
        sourceDist.put("KEYWORD", zeroIfNull(summary.getTotalKeywordSource()));

        List<MatchMonitorVO.ScoreBucket> scoreBuckets = new ArrayList<>();
        if (buckets != null) {
            scoreBuckets.add(new MatchMonitorVO.ScoreBucket("未命中", zeroIfNull(buckets.getNoHit())));
            scoreBuckets.add(new MatchMonitorVO.ScoreBucket("[0,0.3)", zeroIfNull(buckets.getB0_03())));
            scoreBuckets.add(new MatchMonitorVO.ScoreBucket("[0.3,0.5)", zeroIfNull(buckets.getB03_05())));
            scoreBuckets.add(new MatchMonitorVO.ScoreBucket("[0.5,0.7)", zeroIfNull(buckets.getB05_07())));
            scoreBuckets.add(new MatchMonitorVO.ScoreBucket("[0.7,0.9)", zeroIfNull(buckets.getB07_09())));
            scoreBuckets.add(new MatchMonitorVO.ScoreBucket("[0.9,1.0]", zeroIfNull(buckets.getB09_10())));
        }

        List<MatchMonitorVO.RecentLowMatch> recentLow = new ArrayList<>(low.size());
        for (MatchLowMatchVO m : low) {
            recentLow.add(new MatchMonitorVO.RecentLowMatch(
                    m.getGroupId(), m.getTopScore(), m.getEvidenceLevel(), m.getOccurredAt()));
        }

        MatchMonitorVO vo = new MatchMonitorVO();
        vo.setTotalRetrievals(total);
        vo.setRecallHitCount(hit);
        vo.setRecallHitRate(recallRate);
        vo.setAvgLatencyMs(summary.getAvgLatencyMs());
        vo.setAvgTopScore(summary.getAvgTopScore());
        vo.setAvgScore(summary.getAvgScore());
        vo.setEvidenceLevelDistribution(levelDist);
        vo.setSourceDistribution(sourceDist);
        vo.setScoreBuckets(scoreBuckets);
        vo.setRecentLowMatch(recentLow);
        return vo;
    }

    private long zeroIfNull(Long value) {
        return value == null ? 0L : value;
    }
}
