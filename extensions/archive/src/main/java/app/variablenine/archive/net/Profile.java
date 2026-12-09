package app.variablenine.archive.net;

import org.json.JSONObject;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Future;
import java.util.concurrent.SynchronousQueue;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import app.variablenine.archive.core.Log;
import app.variablenine.archive.core.Notice;
import app.variablenine.archive.gql.Comments;
import app.variablenine.archive.gql.Feed;
import app.variablenine.archive.gql.Notes;
import app.variablenine.archive.gql.Page;
import app.variablenine.archive.gql.Posts;
import app.variablenine.archive.merge.Cursor;
import app.variablenine.archive.merge.Merger;
import app.variablenine.archive.shift.ArcticShift;
import app.variablenine.archive.shift.Thing;
import okhttp3.Interceptor;
import okhttp3.MediaType;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;

/**
 * Loads one page of a list on a profile: Reddit's page and the archive's, asked for at
 * the same time and put together.
 *
 * <p>The rule everything here follows: the app must never be worse off than without
 * the patch. Whatever goes wrong on our side, the app gets Reddit's own answer, exactly
 * as Reddit sent it. The one thing that is passed on as a failure is a failure of
 * Reddit's own request, because that is what the app would have seen anyway.</p>
 */
final class Profile {

    /** How long a page waits for the archive. The archive's own time limits are a little longer. */
    private static final long ARCHIVE_NS = TimeUnit.MILLISECONDS.toNanos(7_000);
    /** How long a page then waits for what is asked about the rows that were added. */
    private static final long DETAILS_NS = TimeUnit.MILLISECONDS.toNanos(3_000);
    /**
     * Things Reddit is asked about at once. The app itself asks about the posts of a
     * list 35 at a time, so that many are known to be answered.
     */
    private static final int LOOKUP_AT_ONCE = 35;
    private static final long SLICE_NS = TimeUnit.MILLISECONDS.toNanos(100);
    /**
     * When the archive says "not now, try in so many seconds" in the middle of a list,
     * the page waits that long once, up to this. The alternative is a list that ends
     * early, and it would end early at the same place on every new try.
     */
    private static final long PATIENCE_MS = 30_000;
    /** How often a page that turned out empty is merged once more before it is given up. */
    private static final int EXTRA_ROUNDS = 3;

    private static final Feed COMMENTS = new Comments();
    private static final Feed POSTS = new Posts();

    /**
     * Stops the questions to Reddit about things by their ids for a while when Reddit
     * keeps turning them down. They are built here and not by the app, so Reddit's
     * server may stop taking them one day. Asking on regardless would be of no use.
     */
    private static final class Breaker {
        private static final int TRIES = 3;
        private static final long PAUSE_NS = TimeUnit.MINUTES.toNanos(10);

        private int failures;
        private long pausedUntil;

        synchronized boolean open() {
            if (failures < TRIES) return true;
            if (System.nanoTime() - pausedUntil < 0) return false;
            // One more try after the pause.
            failures = TRIES - 1;
            return true;
        }

        synchronized void failed() {
            if (++failures >= TRIES) pausedUntil = System.nanoTime() + PAUSE_NS;
        }

        synchronized void worked() {
            failures = 0;
        }
    }

    private static final Breaker COMMENT_LOOKUPS = new Breaker();
    private static final Breaker POST_LOOKUPS = new Breaker();

    /** For tests: forgets what was learned about Reddit's answers. */
    static void reset() {
        COMMENT_LOOKUPS.worked();
        POST_LOOKUPS.worked();
    }

    private Profile() {
    }

    /** Created with the first profile that is opened, not when the app starts. */
    private static final class Pool {
        static final ExecutorService THREADS = new ThreadPoolExecutor(0, 4, 30, TimeUnit.SECONDS,
                new SynchronousQueue<Runnable>(), new ThreadFactory() {
            @Override
            public Thread newThread(Runnable work) {
                Thread thread = new Thread(work, "ProfileArchive");
                thread.setDaemon(true);
                return thread;
            }
        });
    }

    /** The call was given up by the app: the person left the screen. */
    private static final class Canceled extends Exception {
        Canceled() {
            super(null, null, false, false);
        }
    }

    private interface Work<T> {
        T run(ArcticShift.Call call) throws Exception;
    }

    /** Something the archive is being asked. */
    private static final class Asking<T> {
        final ArcticShift.Call call = new ArcticShift.Call();
        Future<T> future;

        void cancel() {
            call.cancel();
            Future<T> f = future;
            if (f != null) f.cancel(true);
        }
    }

    /** What a request of the app asks for, as far as it concerns us. */
    private static final class Plan {
        final Feed feed;
        final GqlRequest gql;
        final String user;
        /** Where the list stands. Null: the app sent a cursor of ours that cannot be read. */
        final Cursor state;
        final boolean first;
        /** What Reddit is asked. Null: nothing, Reddit's own list has ended. */
        final Request live;

        Plan(Feed feed, GqlRequest gql, String user, Cursor state, boolean first, Request live) {
            this.feed = feed;
            this.gql = gql;
            this.user = user;
            this.state = state;
            this.first = first;
            this.live = live;
        }

        /** @return null for a request that is passed on untouched */
        static Plan of(Request request, String operation) {
            try {
                Feed feed = Comments.OPERATION.equals(operation) ? COMMENTS
                        : Posts.OPERATION.equals(operation) ? POSTS : null;
                if (feed == null) return null;
                GqlRequest gql = GqlRequest.parse(request, operation);
                if (gql == null) return null;
                String user = feed.user(gql.variables);
                if (!ArcticShift.isUserName(user)) return null;

                Object after = gql.variables.opt("after");
                if (after == null || after == JSONObject.NULL) {
                    return new Plan(feed, gql, user, Cursor.start(), true, request);
                }
                // A cursor of Reddit's: a list whose first page was handed on untouched. It stays that way.
                if (!(after instanceof String) || !Cursor.isOurs((String) after)) return null;
                Cursor state = Cursor.decode((String) after);
                if (state == null) return new Plan(feed, gql, user, null, false, null);
                Request live = state.liveDone ? null : gql.with("after", state.live);
                return new Plan(feed, gql, user, state, false, live);
            } catch (Throwable t) {
                Log.w("request not understood", t);
                return null;
            }
        }
    }

    static Response load(Interceptor.Chain chain, Request request, String operation) throws IOException {
        final Plan plan = Plan.of(request, operation);
        if (plan == null) return chain.proceed(request);
        if (plan.state == null) return fresh(request, plan, null);

        // The archive and Reddit are asked at the same time.
        Asking<ArcticShift.Page> archive = search(plan, plan.state.before);
        long deadline = System.nanoTime() + ARCHIVE_NS;

        Response live = null;
        String text = null;
        MediaType type = null;
        if (plan.live != null) {
            try {
                live = chain.proceed(plan.live);
            } catch (Throwable t) {
                cancel(archive);
                throw t;
            }
            if (!live.isSuccessful() || isMultipart(live)) {
                cancel(archive);
                return live;
            }
            try {
                ResponseBody body = live.body();
                type = body.contentType();
                text = body.string();
            } catch (IOException e) {
                cancel(archive);
                throw e;
            } catch (RuntimeException e) {
                cancel(archive);
                throw new IOException("unreadable response");
            } finally {
                // Reading closes what is read from, not the response. Left open, it would
                // block every further request of this call.
                try {
                    live.close();
                } catch (Throwable ignored) {
                    // Nothing depends on it.
                }
            }
        }

        // From here on Reddit's answer is in our hands. It is handed on, changed or not.
        String out = null;
        boolean canceled = false;
        try {
            out = merge(plan, chain, text, archive, deadline);
        } catch (Canceled e) {
            canceled = true;
        } catch (Throwable t) {
            Log.w("page not merged", t);
        } finally {
            cancel(archive);
        }
        if (canceled) throw new IOException("Canceled");

        if (live == null) return fresh(request, plan, out);
        try {
            return Responses.replace(live, out != null ? out : text, type);
        } catch (Throwable t) {
            Log.w("answer not built", t);
            throw new IOException("Profile archive: answer not built");
        }
    }

    /** The answer to a request that Reddit was not asked. Without a text, the end of the list. */
    private static Response fresh(Request request, Plan plan, String out) throws IOException {
        try {
            if (out == null) {
                out = plan.feed.write(plan.feed.none(), new Merger.Result<String, Thing>(), new Notes());
            }
            return Responses.fresh(request, out);
        } catch (Throwable t) {
            Log.w("answer not built", t);
            throw new IOException("Profile archive: answer not built");
        }
    }

    /**
     * @param text Reddit's answer. Null: Reddit was not asked.
     * @return the answer for the app. Null: Reddit's answer as it is, or without one, the end of the list.
     */
    private static String merge(Plan plan, Interceptor.Chain chain, String text,
                                Asking<ArcticShift.Page> archive, long deadline) throws Exception {
        Feed feed = plan.feed;
        Page page = text == null ? feed.none() : feed.read(text);
        if (page == null) return null;

        Cursor state = plan.state;
        List<Merger.Live<String>> entries = page.entries;
        boolean hasNext = page.hasNext;

        ArcticShift.Page answer = await(archive, deadline, chain);
        if (answer == null && !plan.first) answer = oncePatiently(plan, state.before, chain);

        Merger.Result<String, Thing> result = null;
        Notes notes = new Notes();
        boolean sorted = true;
        // The archive answered every time it was asked, and there is still nothing to show.
        boolean nothing = false;
        int keptBack = 0;
        for (int round = 0; answer != null; round++) {
            result = Merger.merge(state, entries, hasNext, page.next, answer.things, answer.more);
            if (result == null) {
                sorted = false;
                break;
            }
            keptBack += describe(plan, chain, result, notes);
            // A page without rows that is not the last would have the app ask for the next
            // at once. What it would get is put together here and now instead.
            Cursor next = result.next;
            if (!result.rows.isEmpty() || next == null || !(next.again || next.liveDone)) break;
            state = next;
            result = null;
            if (round >= EXTRA_ROUNDS) {
                nothing = true;
                break;
            }
            if (state.liveDone) {
                entries = Collections.emptyList();
                hasNext = false;
            }
            answer = await(search(plan, state.before), System.nanoTime() + ARCHIVE_NS, chain);
        }

        // The archive had posts for this page, and every one of them is kept from this person.
        boolean allKeptBack = keptBack > 0 && (result == null || result.added == 0);
        if (allKeptBack) Notice.show("Profile archive: Reddit does not show some archived posts to your account.");

        if (result == null) {
            // An empty page that claims to have a next one is never made here: at the top
            // of a list the app would wait on it for good, further down it would ask on and on.
            String why = nothing || !sorted || allKeptBack ? null : "Profile archive: no answer from Arctic Shift.";
            // Nothing was promised yet: the list stays Reddit's own, from this page to its end.
            if (plan.first && (nothing || state == plan.state)) {
                if (why != null) Notice.show(why + " This is Reddit's list only.");
                return null;
            }
            if (state.liveDone) {
                if (why != null) Notice.show(why + " Pull down to refresh and try again.");
                return state == plan.state ? null : feed.write(page, ended(), new Notes());
            }
            if (why != null) Notice.show(why + " Archived items may be missing here.");
            result = Merger.withoutArchive(state, entries, hasNext, page.next);
        }
        if (feed.posts()) {
            List<String> ids = new ArrayList<>();
            for (Merger.Row<String, Thing> row : result.rows) {
                if (row.archived != null) ids.add(row.archived.id);
            }
            Hydration.remember(ids);
        }
        return feed.write(page, result, notes);
    }

    /**
     * Finds out what is to be known about the rows that come from the archive, and takes
     * out the ones that Reddit keeps from this person.
     *
     * @return how many rows were taken out
     */
    private static int describe(Plan plan, Interceptor.Chain chain, Merger.Result<String, Thing> result,
                                Notes notes) throws Canceled {
        List<Thing> added = new ArrayList<>();
        for (Merger.Row<String, Thing> row : result.rows) {
            if (row.archived != null) added.add(row.archived);
        }
        if (added.isEmpty()) return 0;
        try {
            details(plan, chain, added, notes);
        } catch (Canceled e) {
            throw e;
        } catch (Throwable t) {
            Log.w("details", t);
        }
        int keptBack = 0;
        for (java.util.Iterator<Merger.Row<String, Thing>> rows = result.rows.iterator(); rows.hasNext(); ) {
            Thing thing = rows.next().archived;
            if (thing != null && plan.feed.withheld(thing, notes)) {
                rows.remove();
                result.added--;
                keptBack++;
            }
        }
        return keptBack;
    }

    private static Merger.Result<String, Thing> ended() {
        return new Merger.Result<>();
    }

    /**
     * What is known only by asking again: the titles of the posts that comments are
     * under, from the archive, and what Reddit says about the added things today.
     */
    private static void details(Plan plan, Interceptor.Chain chain, List<Thing> added, Notes notes)
            throws Canceled {
        long deadline = System.nanoTime() + DETAILS_NS;
        Feed feed = plan.feed;

        Asking<Map<String, String>> titles = null;
        if (!feed.posts()) {
            final Set<String> untitled = new LinkedHashSet<>();
            for (Thing comment : added) {
                if (comment.linkTitle == null) untitled.add(comment.linkId);
            }
            if (!untitled.isEmpty()) {
                titles = ask(new Work<Map<String, String>>() {
                    @Override
                    public Map<String, String> run(ArcticShift.Call call) throws Exception {
                        return ArcticShift.titles(call, untitled);
                    }
                });
            }
        }

        try {
            lookup(plan, chain, added, notes, deadline);
            Map<String, String> found = await(titles, deadline, chain);
            if (found != null) notes.titles.putAll(found);
        } finally {
            cancel(titles);
        }
    }

    /**
     * Asks Reddit about things by their ids, with one of the app's own operations, sent
     * the way the app sends it. A failure here costs the labels their detail and nothing else.
     */
    private static void lookup(Plan plan, Interceptor.Chain chain, List<Thing> things, Notes notes,
                               long deadline) throws Canceled {
        Feed feed = plan.feed;
        Breaker breaker = feed.posts() ? POST_LOOKUPS : COMMENT_LOOKUPS;
        for (int from = 0; from < things.size(); from += LOOKUP_AT_ONCE) {
            if (chain.call().isCanceled()) throw new Canceled();
            if (System.nanoTime() >= deadline || !breaker.open()) return;
            List<Thing> some = things.subList(from, Math.min(things.size(), from + LOOKUP_AT_ONCE));
            Response response = null;
            try {
                Request request = plan.gql.other(feed.lookupOperation(), feed.lookupId(),
                        feed.lookupVariables(some));
                response = chain.proceed(request);
                Map<String, JSONObject> now = !response.isSuccessful() || isMultipart(response) ? null
                        : feed.readLookup(response.body().string());
                if (now == null) {
                    breaker.failed();
                    return;
                }
                breaker.worked();
                note(some, now, notes);
            } catch (Throwable t) {
                if (chain.call().isCanceled()) throw new Canceled();
                Log.w("lookup", t);
                breaker.failed();
                return;
            } finally {
                if (response != null) {
                    try {
                        response.close();
                    } catch (Throwable ignored) {
                        // Nothing depends on it.
                    }
                }
            }
        }
    }

    /**
     * Takes in Reddit's answer about some things. A thing that is missing from the answer
     * counts as gone from Reddit, with one exception: if the answer holds the first
     * things asked about and none of the later ones, it may have been cut short, and
     * nothing is concluded about the ones that are missing.
     */
    private static void note(List<Thing> asked, Map<String, JSONObject> now, Notes notes) {
        int lastFound = -1;
        int firstMissing = -1;
        for (int i = 0; i < asked.size(); i++) {
            if (now.containsKey(asked.get(i).id)) lastFound = i;
            else if (firstMissing < 0) firstMissing = i;
        }
        boolean cutShort = firstMissing >= 10 && lastFound < firstMissing;
        for (Thing thing : asked) {
            JSONObject answer = now.get(thing.id);
            if (answer != null) notes.now.put(thing.id, answer);
            if (answer != null || !cutShort) notes.asked.add(thing.id);
        }
    }

    private static Asking<ArcticShift.Page> search(final Plan plan, final long notNewerThan) {
        return ask(new Work<ArcticShift.Page>() {
            @Override
            public ArcticShift.Page run(ArcticShift.Call call) throws Exception {
                return ArcticShift.search(call, plan.feed.posts(), plan.user, notNewerThan);
            }
        });
    }

    /** Waits out a short "not now" of the archive and asks once more. */
    private static ArcticShift.Page oncePatiently(Plan plan, long notNewerThan, Interceptor.Chain chain)
            throws Canceled {
        long wait = ArcticShift.pauseLeft();
        if (wait <= 0 || wait > PATIENCE_MS) return null;
        long until = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(wait + 250);
        while (true) {
            if (chain.call().isCanceled()) throw new Canceled();
            long left = until - System.nanoTime();
            if (left <= 0) break;
            try {
                TimeUnit.NANOSECONDS.sleep(Math.min(left, SLICE_NS));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return null;
            }
        }
        return await(search(plan, notNewerThan), System.nanoTime() + ARCHIVE_NS, chain);
    }

    /** @return null if the archive is being left alone, or too much is being asked of it already */
    private static <T> Asking<T> ask(final Work<T> work) {
        try {
            if (!ArcticShift.available()) return null;
            final Asking<T> asking = new Asking<>();
            asking.future = Pool.THREADS.submit(new java.util.concurrent.Callable<T>() {
                @Override
                public T call() throws Exception {
                    return work.run(asking.call);
                }
            });
            return asking;
        } catch (Throwable t) {
            return null;
        }
    }

    /** @return the answer, or null if there is none in time */
    private static <T> T await(Asking<T> asking, long deadline, Interceptor.Chain chain) throws Canceled {
        if (asking == null) return null;
        try {
            while (true) {
                if (chain.call().isCanceled()) throw new Canceled();
                long left = deadline - System.nanoTime();
                if (left <= 0) return null;
                try {
                    return asking.future.get(Math.min(left, SLICE_NS), TimeUnit.NANOSECONDS);
                } catch (TimeoutException notYet) {
                    // Look whether the app still wants the page, then wait on.
                }
            }
        } catch (Canceled e) {
            throw e;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return null;
        } catch (Throwable t) {
            // The archive failed. ArcticShift has counted it.
            return null;
        } finally {
            asking.cancel();
        }
    }

    private static void cancel(Asking<?> asking) {
        if (asking != null) asking.cancel();
    }

    /** An answer that arrives in parts. The app asks for those in one place only, and not on a profile. */
    private static boolean isMultipart(Response response) {
        String type = response.header("Content-Type");
        return type != null && type.trim().toLowerCase(java.util.Locale.ROOT).startsWith("multipart/");
    }
}
