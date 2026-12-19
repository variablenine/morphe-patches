package app.variablenine.archive.net;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.json.JSONObject;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.util.Collections;

import app.variablenine.archive.core.FeaturesTesting;
import app.variablenine.archive.core.NoticeTesting;
import app.variablenine.archive.core.OwnTesting;
import app.variablenine.archive.core.ViewerTesting;
import app.variablenine.archive.gql.ThreadSample;
import app.variablenine.archive.shift.ArcticShift;
import app.variablenine.archive.shift.ShiftTesting;
import okhttp3.Response;

/** The comments of a post on their way from Reddit to the app, with the archive asked in between. */
public class PostPageTest {

    private static final long THEN = 1_800_000_000L;

    private FakeArchive archive;
    private MiniApp app;
    private ThreadSample sample;

    @Before
    public void setUp() throws Exception {
        archive = new FakeArchive();
        ShiftTesting.pointAt(archive.base());
        Profile.reset();
        PostPage.reset();
        app = new MiniApp();
        NoticeTesting.listen();
        // A post with one comment that is gone and one that answers it.
        sample = new ThreadSample();
        sample.comment(0, null, "c0", "Someone", "hello");
        sample.gap(1, "t1_c0", "MODERATOR");
        sample.comment(2, "t1_gone1", "c2", "Someone", "what did it say?");
        archive.comment("gone1", THEN, "Alice", "the text that was removed").put("link_id", "t3_post1");
    }

    @After
    public void tearDown() {
        PostPage.reset();
        ShiftTesting.restore();
        OwnTesting.restore();
        ViewerTesting.restore();
        NoticeTesting.restore();
        FeaturesTesting.restore();
        archive.close();
    }

    /** What the app receives when it asks for comments and Reddit answers this. */
    private String load(String operation, String reddit) throws Exception {
        app.reddit.canned = reddit;
        JSONObject variables = new JSONObject().put("id", "t3_post1").put("sortType", "CONFIDENCE");
        try (Response response = app.client.newCall(app.request(operation, variables)).execute()) {
            assertEquals(200, response.code());
            // What the app's own code reads off an answer stays on it.
            assertEquals("kept", response.header("x-reddit-something"));
            return response.body().string();
        }
    }

    private static String textOf(String answer, String id) throws Exception {
        JSONObject node = ThreadSample.nodeOf(answer, id);
        return node == null ? null : node.getJSONObject("content").getString("markdown");
    }

    @Test
    public void aCommentThatIsGoneComesBackWithTheArchivesText() throws Exception {
        String out = load("PostComments", sample.text());
        assertEquals("the text that was removed", textOf(out, "gone1"));
        assertEquals("hello", textOf(out, "c0"));
        // One question, about that comment and no other, and nothing in it about who asks.
        assertEquals(1, archive.asked.size());
        assertEquals("/api/comments/ids", archive.asked.get(0).encodedPath());
        assertEquals("gone1", archive.asked.get(0).queryParameter("ids"));
        assertNull(archive.headers.get(0).get("Authorization"));
        assertTrue(NoticeTesting.said().isEmpty());
        // Reddit was asked what the app asked, once.
        assertEquals(1, app.reddit.asked("PostComments"));
    }

    @Test
    public void theAnswerAboutOneCommentIsFilledTheSameWay() throws Exception {
        String out = load("GetCommentByIdWithChildren", sample.textOfComment());
        assertEquals("the text that was removed", textOf(out, "gone1"));
    }

    @Test
    public void commentsWithNothingMissingAreHandedOnAsTheyAreAndNobodyIsAsked() throws Exception {
        sample = new ThreadSample();
        sample.comment(0, null, "c0", "Someone", "hello");
        String reddit = sample.text();
        assertEquals(reddit, load("PostComments", reddit));
        assertTrue(archive.asked.isEmpty());
    }

    @Test
    public void withoutThePatchForItNothingIsDone() throws Exception {
        FeaturesTesting.applied(true, false);
        String reddit = sample.text();
        assertEquals(reddit, load("PostComments", reddit));
        assertTrue(archive.asked.isEmpty());
    }

    @Test
    public void anArchiveThatTakesTooLongDoesNotHoldTheCommentsAndItsAnswerIsKept() throws Exception {
        PostPage.waitNs = 150_000_000L;
        archive.hold();
        String reddit = sample.text();
        assertEquals(reddit, load("PostComments", reddit));
        assertEquals(Collections.singletonList(Messages.COMMENTS_LATE), NoticeTesting.said());

        // The question was not given up. Once it is answered, the next look has the text,
        // and the archive is not asked again.
        archive.release();
        String out = null;
        for (int i = 0; i < 200 && (out == null || textOf(out, "gone1") == null); i++) {
            Thread.sleep(25);
            out = load("PostComments", reddit);
        }
        assertNotNull(out);
        assertEquals("the text that was removed", textOf(out, "gone1"));
        assertEquals(1, archive.asked.size());
    }

    @Test
    public void anArchiveThatFailsLeavesRedditsAnswerAndSaysSo() throws Exception {
        archive.mode = "down";
        String reddit = sample.text();
        assertEquals(reddit, load("PostComments", reddit));
        assertEquals(Collections.singletonList(Messages.noComments(ArcticShift.Trouble.DOWN)), NoticeTesting.said());
    }

    @Test
    public void whatRedditSendsThatIsNoListOfCommentsIsHandedOn() throws Exception {
        for (String reddit : new String[]{"<html>Too many requests</html>", "",
                "{\"errors\":[{\"message\":\"no\"}],\"data\":null}", "{\"data\":{\"postInfoById\":null}}"}) {
            assertEquals(reddit, load("PostComments", reddit));
        }
        assertTrue(archive.asked.isEmpty());
        assertTrue(NoticeTesting.said().isEmpty());
    }

    @Test
    public void whoeverIsShownNoMatureContentGetsNothingUnderAPostThatMayBeMature() throws Exception {
        ViewerTesting.mature(false);
        // Reddit marks the post.
        sample.mature = Boolean.TRUE;
        String marked = sample.text();
        assertEquals(marked, load("PostComments", marked));
        // Reddit does not say, and has not said before.
        PostPage.reset();
        String later = sample.nextText();
        assertEquals(later, load("PostComments", later));
        assertTrue(archive.asked.isEmpty());

        // Reddit says the post is not marked: then, and for the comments loaded after them.
        sample.mature = Boolean.FALSE;
        assertEquals("the text that was removed", textOf(load("PostComments", sample.text()), "gone1"));
        assertEquals("the text that was removed", textOf(load("PostComments", later), "gone1"));
    }

    @Test
    public void whoeverIsShownMatureContentGetsTheTextUnderAnyPost() throws Exception {
        ViewerTesting.mature(true);
        sample.mature = Boolean.TRUE;
        assertEquals("the text that was removed", textOf(load("PostComments", sample.text()), "gone1"));
    }
}
