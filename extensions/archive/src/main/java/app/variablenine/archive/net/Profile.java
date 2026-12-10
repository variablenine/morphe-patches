package app.variablenine.archive.net;

import org.json.JSONObject;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Future;
import java.util.concurrent.SynchronousQueue;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import app.variablenine.archive.core.Log;
import app.variablenine.archive.core.Notice;
import app.variablenine.archive.core.Own;
import app.variablenine.archive.core.Viewer;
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
    /** The two waits above. Tests make them shorter. */
    static volatile long archiveNs = ARCHIVE_NS;
    static volatile long detailsNs = DETAILS_NS;
    /**
     * Things Reddit is asked about in one question. The app itself asks about the posts
     * of a list 35 at a time, so that many are known to be answered.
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
     * keeps turning them down, or keeps not answering them in the time a page can wait.
     * They are built here and not by the app, so Reddit's server may stop taking them
     * one day. Asking on regardless would be of no use.
     */
    private static final class Breaker {
        private static final int TRIES = 3;
        private static final long PAUSE_NS = TimeUnit.MINUTES.toNanos(10);

        private int failures;
        private long pausedUntil;

        synchronized boolean open() {
            if (failures < TRIES) return true;
            long now = System.nanoTime();
            if (now - pausedUntil < 0) return false;
            // One more try after the pause, and one only, though a page asks several
            // questions at once: until it is known how the one went, the pause is on again.
            pausedUntil = now + PAUSE_NS;
            return true;
        }

        synchronized void failed() {
            if (failures < TRIES) failures++;
            if (failures >= TRIES) pausedUntil = System.nanoTime() + PAUSE_NS;
        }

        synchronized void worked() {
            failures = 0;
        }

        /** For tests: the pause is over. */
        synchronized void pauseOver() {
            pausedUntil = System.nanoTime();
        }
    }

    private static final Breaker COMMENT_LOOKUPS = new Breaker();
    private static final Breaker POST_LOOKUPS = new Breaker();

    /** For tests: forgets what was learned about Reddit's answers, and waits as long as in the app again. */
    static void reset() {
        COMMENT_LOOKUPS.worked();
        POST_LOOKUPS.worked();
        archiveNs = ARCHIVE_NS;
        detailsNs = DETAILS_NS;
    }

    /** For tests: the time for which Reddit is not asked about things by their ids is over. */
    static void pauseOver() {
        COMMENT_LOOKUPS.pauseOver();
        POST_LOOKUPS.pauseOver();
    }

    private Profile() {
    }

    /**
     * Created with the first profile that is opened, not when the app starts. A page
     * needs four threads at the most: one for the titles and three for the questions to
     * Reddit. The app can load the two lists of a profile at the same time. Work for
     * which no thread is free is not done, and the page is shown without it.
     */
    private static final class Pool {
        static final ExecutorService THREADS = new ThreadPoolExecutor(0, 8, 30, TimeUnit.SECONDS,
                new SynchronousQueue<Runnable>(), new ThreadFactory() {
            @Override
            public Thread newThread(Runnable work) {
                return new Worker(work);
            }
        });
    }

    /** A thread of ours. */
    private static final class Worker extends Thread {
        /**
         * While the thread runs the call of a {@link Question}: what that call has to
         * send. Read and written by the thread itself and by no other.
         */
        Request sending;

        Worker(Runnable work) {
            super(work, "ProfileArchive");
            setDaemon(true);
        }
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

    /** Something that is being asked while a page waits for the answer. */
    private abstract static class Asking<T> {
        Future<T> future;

        /** Gives the request up, wherever it has got to. */
        abstract void stop();

        /** The answer did not come in the time the page could wait for it. */
        void late() {
        }

        /** Gives up what is not answered yet. */
        final void cancel() {
            Future<T> f = future;
            if (f == null || !f.isDone()) stop();
        }
    }

    /** The archive is being asked. */
    private static final class OfArchive<T> extends Asking<T> {
        final ArcticShift.Call call = new ArcticShift.Call();

        @Override
        void stop() {
            call.cancel();
            Future<T> f = future;
            if (f != null) f.cancel(true);
        }

        @Override
        void late() {
            ArcticShift.tooSlow(call);
        }
    }

    /**
     * Reddit is being asked about some things by their ids.
     *
     * <p>The question is a call of its own, made from the app's call for the list, so
     * that it goes through the app's network code like any request of the app. It is not
     * sent down the chain of the call that waits for the list: the app's network code
     * waits for an answer for as long as it takes, and the one way to end that wait is
     * to give up the call that waits. Giving up the app's own call would lose the list.
     * A call of our own can be given up, and is, when the page can wait no longer.</p>
     */
    private static final class Question extends Asking<Map<String, JSONObject>> {
        final List<Thing> things;
        final okhttp3.Call call;

        Question(List<Thing> things, okhttp3.Call call) {
            this.things = things;
            this.call = call;
        }

        /**
         * Runs the call, on a thread of ours. The call is a copy of the app's call, so
         * it arrives at {@link #load} with the app's request for the list. The thread
         * carries what is to be sent in its place, and that is how the two are told apart.
         *
         * @return what Reddit says, by id. Null: Reddit did not answer the question.
         */
        Map<String, JSONObject> ask(Request request, Feed feed) throws Exception {
            Worker worker = (Worker) Thread.currentThread();
            Response response = null;
            worker.sending = request;
            try {
                response = call.execute();
                if (!response.isSuccessful() || isMultipart(response)) return null;
                return feed.readLookup(response.body().string());
            } catch (Exception e) {
                if (!call.isCanceled()) Log.w("lookup", e);
                throw e;
            } finally {
                worker.sending = null;
                if (response != null) {
                    try {
                        response.close();
                    } catch (Throwable ignored) {
                        // Nothing depends on it.
                    }
                }
            }
        }

        @Override
        void stop() {
            // Given up the way the app gives up a request. The thread is not interrupted:
            // it is inside the app's network code, which ends the call by itself.
            call.cancel();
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
                    // The person's own profile is nobody else's business: see Own. Decided
                    // here, where a list starts, and not again for its later pages.
                    Boolean own = feed.own(gql.variables);
                    if (own != null) Own.said(user, own);
                    if (Own.is(user)) return null;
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
        // A question of our own on its way out: see Question.
        Thread thread = Thread.currentThread();
        if (thread instanceof Worker) {
            Worker worker = (Worker) thread;
            Request ours = worker.sending;
            if (ours != null) {
                worker.sending = null;
                return chain.proceed(ours);
            }
        }

        final Plan plan = Plan.of(request, operation);
        if (plan == null) return chain.proceed(request);
        if (plan.state == null) return fresh(request, plan, null);

        // The archive and Reddit are asked at the same time.
        Asking<ArcticShift.Page> archive = search(plan, plan.state.before);
        long deadline = System.nanoTime() + archiveNs;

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
            answer = await(search(plan, state.before), System.nanoTime() + archiveNs, chain);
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
     * out the ones that Reddit keeps from this person, and the mature ones where the app
     * shows this person no mature content.
     *
     * @return how many rows were taken out because Reddit keeps them from this person
     */
    private static int describe(Plan plan, Interceptor.Chain chain, Merger.Result<String, Thing> result,
                                Notes notes) throws Canceled {
        List<Thing> added = new ArrayList<>();
        for (Merger.Row<String, Thing> row : result.rows) {
            if (row.archived != null) added.add(row.archived);
        }
        if (added.isEmpty()) return 0;
        // Asked once for the page, and before anything is looked up: what is looked up depends on it.
        boolean mature = Viewer.mature();
        try {
            details(plan, chain, added, notes, mature);
        } catch (Canceled e) {
            throw e;
        } catch (Throwable t) {
            Log.w("details", t);
        }
        int keptBack = 0;
        for (java.util.Iterator<Merger.Row<String, Thing>> rows = result.rows.iterator(); rows.hasNext(); ) {
            Thing thing = rows.next().archived;
            if (thing == null) continue;
            if (plan.feed.withheld(thing, notes)) {
                rows.remove();
                result.added--;
                keptBack++;
            } else if (!mature && plan.feed.mature(thing, notes)) {
                // Left out without a word. A message would say that there is something to look for.
                rows.remove();
                result.added--;
            }
        }
        return keptBack;
    }

    private static Merger.Result<String, Thing> ended() {
        return new Merger.Result<>();
    }

    /**
     * What is known only by asking again: about the posts that comments are under, from
     * the archive, and what Reddit says about the added things today.
     *
     * @param mature whether the app shows this person mature content. If it does not, it
     *               has to be known of every comment whether its post is marked as mature.
     */
    private static void details(Plan plan, Interceptor.Chain chain, List<Thing> added, Notes notes,
                                boolean mature) throws Canceled {
        long deadline = System.nanoTime() + detailsNs;
        Feed feed = plan.feed;

        Asking<Map<String, ArcticShift.About>> posts = null;
        if (!feed.posts()) {
            final Set<String> wanted = new LinkedHashSet<>();
            for (Thing comment : added) {
                if (comment.linkTitle == null || (!mature && !comment.over18Known)) wanted.add(comment.linkId);
            }
            if (!wanted.isEmpty()) {
                posts = ask(new Work<Map<String, ArcticShift.About>>() {
                    @Override
                    public Map<String, ArcticShift.About> run(ArcticShift.Call call) throws Exception {
                        return ArcticShift.posts(call, wanted);
                    }
                });
            }
        }

        try {
            lookup(plan, chain, added, notes, deadline);
            Map<String, ArcticShift.About> found = await(posts, deadline, chain);
            if (found != null) {
                for (Map.Entry<String, ArcticShift.About> post : found.entrySet()) {
                    ArcticShift.About about = post.getValue();
                    if (about.title != null) notes.titles.put(post.getKey(), about.title);
                    if (about.mature != null) notes.mature.put(post.getKey(), about.mature);
                }
            }
        } finally {
            cancel(posts);
        }
    }

    /**
     * Asks Reddit about things by their ids, with one of the app's own operations, sent
     * the way the app sends it. All the questions of a page go out together: a page of a
     * hundred things is three of them, and one after the other they would take three
     * times as long. A failure here costs the labels their detail and nothing else.
     */
    private static void lookup(Plan plan, Interceptor.Chain chain, List<Thing> things, Notes notes,
                               long deadline) throws Canceled {
        Breaker breaker = plan.feed.posts() ? POST_LOOKUPS : COMMENT_LOOKUPS;
        List<Question> questions = new ArrayList<>();
        try {
            for (int from = 0; from < things.size(); from += LOOKUP_AT_ONCE) {
                if (chain.call().isCanceled()) throw new Canceled();
                if (!breaker.open()) break;
                Question question = question(plan, chain,
                        things.subList(from, Math.min(things.size(), from + LOOKUP_AT_ONCE)));
                // Not asked, which is not Reddit's doing and is not counted against it.
                if (question == null) break;
                questions.add(question);
            }
            for (Question question : questions) {
                Map<String, JSONObject> now = await(question, deadline, chain);
                if (now == null) {
                    // Turned down, failed, or not answered in time.
                    if (!Thread.currentThread().isInterrupted()) breaker.failed();
                    continue;
                }
                breaker.worked();
                note(question.things, now, notes);
            }
        } finally {
            for (Question question : questions) question.cancel();
        }
    }

    /** Sends one question to Reddit. @return null if it cannot be sent now */
    private static Question question(Plan plan, Interceptor.Chain chain, List<Thing> some) {
        try {
            final Feed feed = plan.feed;
            final Request request = plan.gql.other(feed.lookupOperation(), feed.lookupId(),
                    feed.lookupVariables(some));
            final Question question = new Question(some, chain.call().clone());
            question.future = Pool.THREADS.submit(new Callable<Map<String, JSONObject>>() {
                @Override
                public Map<String, JSONObject> call() throws Exception {
                    return question.ask(request, feed);
                }
            });
            return question;
        } catch (Throwable t) {
            // No thread is free, or the question cannot be put into words.
            return null;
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
        return await(search(plan, notNewerThan), System.nanoTime() + archiveNs, chain);
    }

    /** @return null if the archive is being left alone, or too much is being asked of it already */
    private static <T> Asking<T> ask(final Work<T> work) {
        try {
            if (!ArcticShift.available()) return null;
            final OfArchive<T> asking = new OfArchive<>();
            asking.future = Pool.THREADS.submit(new Callable<T>() {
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

    /**
     * Waits for an answer, and gives up the request if none comes.
     *
     * @return the answer, or null if there is none in time
     */
    private static <T> T await(Asking<T> asking, long deadline, Interceptor.Chain chain) throws Canceled {
        if (asking == null) return null;
        try {
            while (true) {
                if (chain.call().isCanceled()) throw new Canceled();
                long left = deadline - System.nanoTime();
                if (left <= 0) {
                    // An answer that is there is taken, however late it is looked at: the
                    // time may have been used up by something else the page waited for.
                    if (asking.future.isDone()) return asking.future.get();
                    asking.late();
                    return null;
                }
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
            // The request failed. Where failures are counted, the one who made it has counted it.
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
