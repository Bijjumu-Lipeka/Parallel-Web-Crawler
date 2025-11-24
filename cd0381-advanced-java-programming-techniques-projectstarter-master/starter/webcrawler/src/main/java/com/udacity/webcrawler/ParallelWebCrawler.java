package com.udacity.webcrawler;

import com.udacity.webcrawler.json.CrawlResult;
import com.udacity.webcrawler.parser.PageParser;
import com.udacity.webcrawler.parser.PageParserFactory;

import javax.inject.Inject;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentSkipListSet;
import java.util.concurrent.ForkJoinPool;
import java.util.concurrent.RecursiveAction;
import java.util.stream.Collectors;

final class ParallelWebCrawler implements WebCrawler {

    private final Clock clock;
    private final Duration timeout;
    private final int popularWordCount;
    private final ForkJoinPool pool;
    private final PageParserFactory parserFactory;
    private final int maxDepth;
    private final List<java.util.regex.Pattern> ignoredUrls;

    @Inject
    ParallelWebCrawler(
            Clock clock,
            @Timeout Duration timeout,
            @PopularWordCount int popularWordCount,
            @TargetParallelism int threadCount,
            @MaxDepth int maxDepth,
            @IgnoredUrls List<java.util.regex.Pattern> ignoredUrls,
            PageParserFactory parserFactory) {
        this.clock = clock;
        this.timeout = timeout;
        this.popularWordCount = popularWordCount;
        this.parserFactory = parserFactory;
        this.maxDepth = maxDepth;
        this.ignoredUrls = ignoredUrls;
        this.pool = new ForkJoinPool(Math.min(threadCount, getMaxParallelism()));
    }

    @Override
    public CrawlResult crawl(List<String> startingUrls) {
        // FIX: Return empty result if null or empty
        if (startingUrls == null || startingUrls.isEmpty()) {
            return new CrawlResult.Builder()
                    .setUrlsVisited(0)
                    .setWordCounts(Map.of())
                    .build();
        }

        if (maxDepth <= 0) {
            // maxDepth = 0 means do not visit any page
            return new CrawlResult.Builder()
                    .setUrlsVisited(0)
                    .setWordCounts(Map.of())
                    .build();
        }

        Instant deadline = clock.instant().plus(timeout);
        Set<String> visitedUrls = new ConcurrentSkipListSet<>();
        Map<String, Integer> wordCounts = new ConcurrentHashMap<>();

        RecursiveAction rootTask = new RecursiveAction() {
            @Override
            protected void compute() {
                List<CrawlTask> tasks = startingUrls.stream()
                        .map(url -> new CrawlTask(url, deadline, maxDepth, visitedUrls, wordCounts))
                        .collect(Collectors.toList());
                invokeAll(tasks);
            }
        };

        pool.invoke(rootTask);

        return new CrawlResult.Builder()
                .setUrlsVisited(visitedUrls.size())
                .setWordCounts(WordCounts.sort(wordCounts, popularWordCount))
                .build();
    }

    @Override
    public int getMaxParallelism() {
        return Runtime.getRuntime().availableProcessors();
    }

    private class CrawlTask extends RecursiveAction {
        private final String url;
        private final Instant deadline;
        private final int depth;
        private final Set<String> visitedUrls;
        private final Map<String, Integer> wordCounts;

        CrawlTask(String url, Instant deadline, int depth, Set<String> visitedUrls, Map<String, Integer> wordCounts) {
            this.url = url;
            this.deadline = deadline;
            this.depth = depth;
            this.visitedUrls = visitedUrls;
            this.wordCounts = wordCounts;
        }

        @Override
        protected void compute() {
            if (depth == 0 || clock.instant().isAfter(deadline) || visitedUrls.contains(url)) {
                return;
            }

            for (java.util.regex.Pattern pattern : ignoredUrls) {
                if (pattern.matcher(url).matches()) {
                    return;
                }
            }

            visitedUrls.add(url);

            PageParser.Result result = parserFactory.get(url).parse();

            result.getWordCounts().forEach((word, count) ->
                    wordCounts.merge(word, count, Integer::sum));

            List<CrawlTask> subTasks = result.getLinks().stream()
                    .map(link -> new CrawlTask(link, deadline, depth - 1, visitedUrls, wordCounts))
                    .collect(Collectors.toList());

            invokeAll(subTasks);
        }
    }
}
















