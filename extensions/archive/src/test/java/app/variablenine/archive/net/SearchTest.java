package app.variablenine.archive.net;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNotSame;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.TimeUnit;

import app.variablenine.archive.merge.Cursor;
import app.variablenine.archive.shift.ArcticShift;
import app.variablenine.archive.shift.ShiftTesting;

/**
 * A search of the archive by itself, without a page around it: when it asks again, when
 * it stops, what becomes of an answer that nobody waited for.
 */
public class SearchTest {

    private static final String USER = "Some_User-1";

    private FakeArchive archive;
    private final List<Thread> threads = new ArrayList<>();

    @Before
    public void setUp() throws Exception {
        archive = new FakeArchive();
        ShiftTesting.pointAt(archive.base());
        for (int i = 0; i < 5; i++) archive.comment("c" + i, 1_800_000_000L - 60L * i, USER, "archived " + i);
    }

    @After
    public void tearDown() throws Exception {
        ShiftTesting.restore();
        for (Thread thread : threads) thread.join(10_000);
        archive.close();
    }

    /** The search for the comments of somebody, which whoever calls this waits for from then on. */
    private static ArcticShift.Search comments(String user) {
        return ArcticShift.search(false, user, Cursor.NEWEST);
    }

    /** Runs a search the way a page does: on a thread of its own, if it is this caller's to run. */
    private ArcticShift.Search begin(final ArcticShift.Search search) {
        if (search.claim()) {
            Thread thread = new Thread(search::run);
            threads.add(thread);
            thread.start();
        }
        return search;
    }

    private static void over(ArcticShift.Search search) throws Exception {
        search.await(TimeUnit.SECONDS.toNanos(20));
        assertTrue("the search is not over", search.isDone());
    }

    private static void eventually(String what, Callable<Boolean> done) throws Exception {
        long until = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (!done.call()) {
            if (System.nanoTime() - until > 0) fail("never happened: " + what);
            Thread.sleep(10);
        }
    }

    /** Somebody who was promised word, and remembers what they were told. */
    private static final class Told implements ArcticShift.Late {
        final List<ArcticShift.Search> about = Collections.synchronizedList(new ArrayList<ArcticShift.Search>());

        @Override
        public void over(ArcticShift.Search search) {
            about.add(search);
        }
    }

    @Test
    public void anAnswerIsHandedToWhoeverWaitsAndNotKept() throws Exception {
        ArcticShift.Search search = begin(comments(USER));
        over(search);
        assertEquals(5, search.page().things.size());
        assertFalse(search.page().more);
        assertNull(search.trouble());
        assertEquals(1, search.tries());
        search.leave();
        // The next one who asks is given a search of their own.
        ArcticShift.Search next = comments(USER);
        assertNotSame(search, next);
        assertFalse(next.isDone());
        next.leave();
    }

    @Test
    public void anAnswerNobodyWaitedForIsKeptAndTakenOnce() throws Exception {
        archive.delayMs = 300;
        ArcticShift.Search search = begin(comments(USER));
        Told told = new Told();
        assertTrue(search.leaveLate(told));
        over(search);
        eventually("word is given", () -> told.about.size() == 1);
        assertSame(search, told.about.get(0));
        // Whoever asks next is handed that answer. Large and small letters in a name are the same.
        ArcticShift.Search taken = comments(USER.toUpperCase(java.util.Locale.ROOT));
        assertSame(search, taken);
        assertTrue(taken.isDone());
        assertFalse(taken.claim());
        assertEquals(5, taken.page().things.size());
        taken.leave();
        // Once.
        ArcticShift.Search anew = comments(USER);
        assertNotSame(search, anew);
        anew.leave();
        assertEquals(1, archive.asked.size());
        assertEquals(1, told.about.size());
    }

    @Test
    public void whatIsKeptIsKeptForOneKindOfThingOfOnePersonFromOnePlace() throws Exception {
        ArcticShift.Search search = begin(comments(USER));
        assertTrue(search.leaveLate(new Told()));
        over(search);
        for (ArcticShift.Search other : new ArcticShift.Search[]{
                ArcticShift.search(true, USER, Cursor.NEWEST),
                ArcticShift.search(false, "Somebody_Else", Cursor.NEWEST),
                ArcticShift.search(false, USER, 1_700_000_000L)}) {
            assertNotSame(search, other);
            assertFalse(other.isDone());
            other.leave();
        }
        assertSame(search, comments(USER));
    }

    @Test
    public void aKeptAnswerIsNotKeptForever() throws Exception {
        ShiftTesting.keepFor(150);
        ArcticShift.Search search = begin(comments(USER));
        assertTrue(search.leaveLate(new Told()));
        over(search);
        Thread.sleep(400);
        ArcticShift.Search next = comments(USER);
        assertNotSame(search, next);
        next.leave();
    }

    @Test
    public void onlyAFewAnswersAreKept() throws Exception {
        List<ArcticShift.Search> late = new ArrayList<>();
        for (int i = 0; i < 6; i++) {
            ArcticShift.Search search = begin(comments("user" + i));
            assertTrue(search.leaveLate(new Told()));
            over(search);
            late.add(search);
        }
        // The four newest are there, the two oldest have made room.
        for (int i = 5; i >= 2; i--) assertSame("user" + i, late.get(i), comments("user" + i));
        for (int i = 0; i < 2; i++) {
            ArcticShift.Search anew = comments("user" + i);
            assertNotSame("user" + i, late.get(i), anew);
            anew.leave();
        }
    }

    @Test
    public void aSearchThatNobodyWaitsForIsGivenUp() throws Exception {
        archive.mode = "timeout";
        ShiftTesting.waits(300, 300, 300, 300, 300, 300, 300);
        ArcticShift.Search search = begin(comments(USER));
        eventually("the archive is asked", () -> archive.asked.size() == 1);
        search.leave();
        over(search);
        assertEquals(ArcticShift.Trouble.GIVEN_UP, search.trouble());
        assertNull(search.page());
        assertEquals(1, search.tries());
        Thread.sleep(700);
        assertEquals(1, archive.asked.size());
        // Giving up is not a failure of the archive's.
        assertTrue(ArcticShift.available());
    }

    @Test
    public void aSearchSomebodyWasPromisedWordAboutGoesOnWhenTheOthersLeave() throws Exception {
        archive.first.add("timeout");
        ShiftTesting.waits(300, 300, 300, 300, 300, 300, 300);
        ArcticShift.Search search = begin(comments(USER));
        ArcticShift.Search same = begin(comments(USER));
        assertSame(search, same);
        Told told = new Told();
        assertTrue(search.leaveLate(told));
        same.leave();
        over(search);
        assertNotNull(search.page());
        assertEquals(2, search.tries());
        eventually("word is given", () -> told.about.size() == 1);
    }

    @Test
    public void wordIsNotGivenWhileAnotherPageWaitsForTheSameAnswer() throws Exception {
        archive.delayMs = 300;
        ArcticShift.Search search = begin(comments(USER));
        Told told = new Told();
        assertTrue(search.leaveLate(told));
        // The person looks again while the search is on its way. That page waits for the same search.
        ArcticShift.Search same = comments(USER);
        assertSame(search, same);
        assertFalse(same.claim());
        over(same);
        assertEquals(5, same.page().things.size());
        same.leave();
        // It has the answer in front of it: nobody is told to refresh, and nothing is kept.
        Thread.sleep(200);
        assertTrue(told.about.isEmpty());
        ArcticShift.Search next = comments(USER);
        assertNotSame(search, next);
        next.leave();
        assertEquals(1, archive.asked.size());
    }

    @Test
    public void wordIsNotGivenEitherWhenThatPageIsToldWhyThereIsNoAnswer() throws Exception {
        archive.mode = "invalid";
        archive.delayMs = 300;
        ArcticShift.Search search = begin(comments(USER));
        Told told = new Told();
        assertTrue(search.leaveLate(told));
        ArcticShift.Search same = comments(USER);
        assertSame(search, same);
        over(same);
        assertEquals(ArcticShift.Trouble.REFUSED, same.trouble());
        same.leave();
        Thread.sleep(200);
        assertTrue(told.about.isEmpty());
    }

    @Test
    public void whoeverLeavesLateWhenTheSearchIsOverIsPromisedNothing() throws Exception {
        ArcticShift.Search search = begin(comments(USER));
        over(search);
        Told told = new Told();
        assertFalse(search.leaveLate(told));
        assertNotNull(search.page());
        Thread.sleep(100);
        assertTrue(told.about.isEmpty());
        // Nobody was left waiting and nobody was promised anything, and still nothing is kept:
        // the answer was there for the one who waited.
        ArcticShift.Search next = comments(USER);
        assertNotSame(search, next);
        next.leave();
    }

    @Test
    public void aSearchBeginsNoFurtherTryAfterItsTime() throws Exception {
        archive.mode = "timeout";
        ShiftTesting.waits(300, 300, 300, 300, 300, 300, 300);
        ShiftTesting.longestSearch(700);
        ArcticShift.Search search = begin(comments(USER));
        over(search);
        assertEquals(ArcticShift.Trouble.BUSY, search.trouble());
        // At 0, 300 and 600 milliseconds, give or take, and not at 900.
        assertEquals(3, search.tries());
        assertEquals(3, archive.asked.size());
    }

    @Test
    public void aSearchThatCannotBeRunIsOverAtOnce() throws Exception {
        ArcticShift.Search search = comments(USER);
        assertTrue(search.claim());
        search.abandon();
        assertTrue(search.isDone());
        assertEquals(ArcticShift.Trouble.GIVEN_UP, search.trouble());
        assertEquals(0, search.tries());
        search.leave();
        assertNotSame(search, comments(USER));
        assertEquals(0, archive.asked.size());
        assertTrue(ArcticShift.available());
    }

    @Test
    public void aNameThatIsNoneIsNotSearchedFor() throws Exception {
        for (String name : new String[]{null, "", "a b", "a/b", "x&limit=1"}) {
            ArcticShift.Search search = ArcticShift.search(false, name, Cursor.NEWEST);
            assertTrue(search.isDone());
            assertFalse(search.claim());
            assertEquals(ArcticShift.Trouble.GIVEN_UP, search.trouble());
            search.leave();
        }
        assertEquals(0, archive.asked.size());
    }

    @Test
    public void whileTheArchiveIsLeftAloneNoSearchBeginsAndOneThatIsOnItsWayStops() throws Exception {
        archive.mode = "timeout";
        ShiftTesting.waits(400, 400, 400, 400, 400, 400, 400);
        ArcticShift.Search slow = begin(ArcticShift.search(true, USER, Cursor.NEWEST));
        eventually("the archive is asked", () -> archive.asked.size() == 1);
        // Meanwhile three other searches end without an answer, at once.
        archive.mode = "invalid";
        for (int i = 0; i < 3; i++) {
            assertTrue(ArcticShift.available());
            ArcticShift.Search search = comments("user" + i);
            assertTrue(search.claim());
            search.run();
            assertEquals(ArcticShift.Trouble.REFUSED, search.trouble());
            assertEquals(1, search.tries());
            search.leave();
        }
        assertFalse(ArcticShift.available());
        // The one that was waiting for its second try does not make it.
        over(slow);
        assertEquals(ArcticShift.Trouble.PAUSED, slow.trouble());
        assertEquals(1, slow.tries());
        // And none begins.
        ArcticShift.Search search = comments(USER);
        assertTrue(search.isDone());
        assertFalse(search.claim());
        assertEquals(ArcticShift.Trouble.PAUSED, search.trouble());
        search.leave();
        assertEquals(4, archive.asked.size());
    }

    @Test
    public void anAnswerThatWasKeptIsHandedOutEvenWhileTheArchiveIsLeftAlone() throws Exception {
        ArcticShift.Search kept = begin(comments(USER));
        assertTrue(kept.leaveLate(new Told()));
        over(kept);
        archive.mode = "invalid";
        for (int i = 0; i < 3; i++) {
            ArcticShift.Search search = comments("user" + i);
            assertTrue(search.claim());
            search.run();
            search.leave();
        }
        assertFalse(ArcticShift.available());
        assertSame(kept, comments(USER));
    }

    @Test
    public void aShortBreakTheArchiveAsksForIsWaitedOutByTheSearch() throws Exception {
        archive.busyFirst = 1;
        archive.resetSeconds = 1;
        long started = System.nanoTime();
        ArcticShift.Search search = begin(comments(USER));
        over(search);
        long tookMs = (System.nanoTime() - started) / 1_000_000;
        assertNotNull(search.page());
        assertEquals(2, search.tries());
        assertTrue("took " + tookMs, tookMs >= 1_000 && tookMs < 6_000);
        // While it rests, a second search begins all the same, and waits with the first.
        assertTrue(ArcticShift.available());
    }

    @Test
    public void aBreakOfMoreThanHalfAMinuteIsNotWaitedOut() throws Exception {
        archive.mode = "busy";
        archive.resetSeconds = 31;
        long started = System.nanoTime();
        ArcticShift.Search search = begin(comments(USER));
        over(search);
        assertTrue((System.nanoTime() - started) / 1_000_000 < 3_000);
        assertEquals(ArcticShift.Trouble.RESTING, search.trouble());
        assertEquals(1, search.tries());
        assertTrue(ArcticShift.pauseLeft() > 25_000 && ArcticShift.pauseLeft() <= 31_000);
        // Until then no search begins, and none of this is a failure of the archive's.
        ArcticShift.Search next = comments(USER);
        assertTrue(next.isDone());
        assertEquals(ArcticShift.Trouble.RESTING, next.trouble());
        assertEquals(1, archive.asked.size());
        ShiftTesting.pauseOver();
        archive.mode = "invalid";
        for (int i = 0; i < 2; i++) {
            ArcticShift.Search failing = comments("user" + i);
            assertTrue(failing.claim());
            failing.run();
            failing.leave();
        }
        assertTrue(ArcticShift.available());
    }

    @Test
    public void aBreakWithoutANumberIsAMinuteAndOneOfDaysIsTenMinutes() throws Exception {
        archive.mode = "busy";
        archive.resetSeconds = 1_000_000;
        ArcticShift.Search search = begin(comments(USER));
        over(search);
        assertEquals(ArcticShift.Trouble.RESTING, search.trouble());
        assertTrue(ArcticShift.pauseLeft() > 590_000 && ArcticShift.pauseLeft() <= 600_000);
    }
}
