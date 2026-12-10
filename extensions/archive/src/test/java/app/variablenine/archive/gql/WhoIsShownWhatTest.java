package app.variablenine.archive.gql;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.json.JSONObject;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import app.variablenine.archive.shift.ShiftTesting;
import app.variablenine.archive.shift.Thing;

/**
 * What is known about a row before it is decided whether somebody is shown it: whether
 * Reddit keeps its post from them, whether Reddit said anything about the post at all,
 * and whether the post is marked as mature. For a comment, all three are about the post
 * it is under.
 */
public class WhoIsShownWhatTest {

    private static final long CREATED = 1_800_000_000L;

    private static final Feed POSTS = new Posts();
    private static final Feed COMMENTS = new Comments();
    private static final Feed[] BOTH = {POSTS, COMMENTS};

    private static final String UP = "{\"__typename\":\"SubredditPost\",\"id\":\"t3_p1\",\"isNsfw\":false}";
    private static final String UP_ON_A_PROFILE = "{\"__typename\":\"ProfilePost\",\"id\":\"t3_p1\",\"isNsfw\":false}";
    private static final String MARKED = "{\"__typename\":\"SubredditPost\",\"id\":\"t3_p1\",\"isNsfw\":true}";
    /** Reddit returns the post and leaves the mark out. */
    private static final String UNMARKED = "{\"__typename\":\"SubredditPost\",\"id\":\"t3_p1\"}";
    private static final String DELETED = "{\"__typename\":\"DeletedSubredditPost\",\"id\":\"t3_p1\"}";
    /** Not marked itself, in a community for adults. */
    private static final String IN_AN_ADULT_COMMUNITY = "{\"__typename\":\"SubredditPost\",\"id\":\"t3_p1\","
            + "\"isNsfw\":false,\"subreddit\":{\"__typename\":\"Subreddit\",\"isNsfw\":true}}";
    private static final String IN_A_PLAIN_COMMUNITY = "{\"__typename\":\"SubredditPost\",\"id\":\"t3_p1\","
            + "\"isNsfw\":false,\"subreddit\":{\"__typename\":\"Subreddit\",\"isNsfw\":false}}";
    /** A post on somebody's profile, not marked itself, and the profile is one for adults. */
    private static final String ON_AN_ADULT_PROFILE = "{\"__typename\":\"ProfilePost\",\"id\":\"t3_p1\","
            + "\"isNsfw\":false,\"profile\":{\"__typename\":\"Profile\",\"isNsfw\":true}}";
    private static final String ON_A_PLAIN_PROFILE = "{\"__typename\":\"ProfilePost\",\"id\":\"t3_p1\","
            + "\"isNsfw\":false,\"profile\":{\"__typename\":\"Profile\",\"isNsfw\":false}}";
    /** Whose profile the author's is says nothing about a post in a community. */
    private static final String BY_SOMEBODY_WITH_AN_ADULT_PROFILE = "{\"__typename\":\"SubredditPost\","
            + "\"id\":\"t3_p1\",\"isNsfw\":false,\"subreddit\":{\"__typename\":\"Subreddit\",\"isNsfw\":false},"
            + "\"authorInfo\":{\"__typename\":\"Redditor\",\"profile\":{\"isNsfw\":true}}}";
    private static final String DELETED_IN_AN_ADULT_COMMUNITY = "{\"__typename\":\"DeletedSubredditPost\","
            + "\"id\":\"t3_p1\",\"subreddit\":{\"__typename\":\"Subreddit\",\"isNsfw\":true}}";
    private static final String DELETED_ON_A_PROFILE = "{\"__typename\":\"DeletedProfilePost\",\"id\":\"t3_p1\"}";
    private static final String KEPT_BACK = "{\"__typename\":\"UnavailablePost\",\"id\":\"t3_p1\","
            + "\"unavailableReason\":\"UNVERIFIED_AGE\"}";
    /** A kind of answer that no version of the app knows. */
    private static final String STRANGER = "{\"__typename\":\"SomethingNewPost\",\"id\":\"t3_p1\",\"isNsfw\":false}";
    private static final String NAMELESS = "{\"id\":\"t3_p1\",\"isNsfw\":false}";

    @Before
    public void setTheTime() {
        ShiftTesting.setTheTime();
    }

    @After
    public void restoreTheClock() {
        ShiftTesting.restore();
    }

    /**
     * The row of a feed as the archive stores it: the post p1, or a comment under it.
     *
     * @param mark what the record says about the mark of the post. Null: nothing.
     */
    private static Thing row(Feed feed, Boolean mark) throws Exception {
        JSONObject o = new JSONObject().put("created_utc", CREATED).put("author", "someone").put("subreddit", "test");
        if (mark != null) o.put("over_18", mark.booleanValue());
        if (feed.posts()) return Thing.post(o.put("id", "p1").put("title", "A title").put("is_self", true));
        return Thing.comment(o.put("id", "c1").put("body", "what was written").put("link_id", "t3_p1"));
    }

    /** Reddit was not asked about the post, or did not answer. */
    private static Notes unasked() {
        return new Notes();
    }

    /**
     * Reddit was asked about the post and answered the question.
     *
     * @param says what it returned for the post. Null: nothing.
     */
    private static Notes asked(Feed feed, String says) throws Exception {
        Notes notes = new Notes();
        if (feed.posts()) {
            notes.asked.add("p1");
            if (says != null) notes.now.put("p1", new JSONObject(says));
        } else {
            notes.postsAsked.add("p1");
            if (says != null) notes.posts.put("p1", new JSONObject(says));
        }
        return notes;
    }

    @Test
    public void onlyWhatRedditSaysItKeepsBackIsWithheld() throws Exception {
        for (Feed feed : BOTH) {
            Thing row = row(feed, false);
            assertTrue(feed.withheld(row, asked(feed, KEPT_BACK)));
            assertFalse(feed.withheld(row, unasked()));
            assertFalse(feed.withheld(row, asked(feed, null)));
            for (String says : new String[]{UP, UP_ON_A_PROFILE, MARKED, DELETED, DELETED_ON_A_PROFILE, STRANGER,
                    NAMELESS}) {
                assertFalse(says, feed.withheld(row, asked(feed, says)));
            }
        }
    }

    @Test
    public void whatRedditSaysAboutACommentItselfSaysNothingAboutWhoMaySeeIt() throws Exception {
        Thing comment = row(COMMENTS, false);
        // Reddit was asked about the comment, and returned it. About its post nothing is known.
        Notes notes = new Notes();
        notes.asked.add("c1");
        notes.now.put("c1", new JSONObject("{\"__typename\":\"Comment\",\"id\":\"t1_c1\"}"));
        assertFalse(COMMENTS.answered(comment, notes));
        assertFalse(COMMENTS.withheld(comment, notes));
        assertEquals(Boolean.FALSE, COMMENTS.mature(comment, notes));
        assertNull(COMMENTS.mature(row(COMMENTS, null), notes));
        // An answer about another post is no answer about this one.
        notes.postsAsked.add("p2");
        notes.posts.put("p2", new JSONObject(KEPT_BACK.replace("t3_p1", "t3_p2")));
        assertFalse(COMMENTS.answered(comment, notes));
        assertFalse(COMMENTS.withheld(comment, notes));
    }

    @Test
    public void anAnswerCountsOnlyIfItIsUnderstood() throws Exception {
        for (Feed feed : BOTH) {
            Thing row = row(feed, false);
            assertFalse(feed.answered(row, unasked()));
            // Reddit answered the question and returned nothing for this post: it is gone.
            assertTrue(feed.answered(row, asked(feed, null)));
            for (String says : new String[]{UP, UP_ON_A_PROFILE, MARKED, UNMARKED, DELETED, DELETED_ON_A_PROFILE}) {
                assertTrue(says, feed.answered(row, asked(feed, says)));
            }
            // Something this version does not know may be a new way of saying no.
            assertFalse(feed.answered(row, asked(feed, STRANGER)));
            assertFalse(feed.answered(row, asked(feed, NAMELESS)));
            // Kept back is a no, which is asked about before anything else.
            assertFalse(feed.answered(row, asked(feed, KEPT_BACK)));
        }
    }

    @Test
    public void oneWordThatAPostIsMatureIsEnough() throws Exception {
        for (Feed feed : BOTH) {
            // The archive's record of the row says so.
            assertEquals(Boolean.TRUE, feed.mature(row(feed, true), unasked()));
            assertEquals(Boolean.TRUE, feed.mature(row(feed, true), asked(feed, UP)));
            assertEquals(Boolean.TRUE, feed.mature(row(feed, true), asked(feed, DELETED)));
            // Reddit says so today.
            assertEquals(Boolean.TRUE, feed.mature(row(feed, false), asked(feed, MARKED)));
            assertEquals(Boolean.TRUE, feed.mature(row(feed, null), asked(feed, MARKED)));
            // Reddit says that the community is one for adults: with the post, or with what is left of it.
            assertEquals(Boolean.TRUE, feed.mature(row(feed, false), asked(feed, IN_AN_ADULT_COMMUNITY)));
            assertEquals(Boolean.TRUE, feed.mature(row(feed, null), asked(feed, IN_AN_ADULT_COMMUNITY)));
            assertEquals(Boolean.TRUE, feed.mature(row(feed, false), asked(feed, DELETED_IN_AN_ADULT_COMMUNITY)));
            // Or that the profile the post is on is one for adults.
            assertEquals(Boolean.TRUE, feed.mature(row(feed, false), asked(feed, ON_AN_ADULT_PROFILE)));
            assertEquals(Boolean.TRUE, feed.mature(row(feed, null), asked(feed, ON_AN_ADULT_PROFILE)));
            // A yes is taken from an answer of a kind that is not known, too.
            assertEquals(Boolean.TRUE, feed.mature(row(feed, false), asked(feed, STRANGER.replace("false", "true"))));
        }
        // For a comment there is the archive's record of the post as well.
        Notes notes = asked(COMMENTS, UP);
        notes.mature.put("p1", true);
        assertEquals(Boolean.TRUE, COMMENTS.mature(row(COMMENTS, false), notes));
        assertEquals(Boolean.TRUE, COMMENTS.mature(row(COMMENTS, null), notes));
    }

    @Test
    public void notMatureTakesSomebodySayingSo() throws Exception {
        for (Feed feed : BOTH) {
            // The archive's record says that the post was not marked.
            assertEquals(Boolean.FALSE, feed.mature(row(feed, false), unasked()));
            assertEquals(Boolean.FALSE, feed.mature(row(feed, false), asked(feed, null)));
            assertEquals(Boolean.FALSE, feed.mature(row(feed, false), asked(feed, DELETED)));
            // Reddit returns the post today, and says that it is not marked.
            assertEquals(Boolean.FALSE, feed.mature(row(feed, null), asked(feed, UP)));
            assertEquals(Boolean.FALSE, feed.mature(row(feed, null), asked(feed, UP_ON_A_PROFILE)));
            assertEquals(Boolean.FALSE, feed.mature(row(feed, false), asked(feed, UP)));
            assertEquals(Boolean.FALSE, feed.mature(row(feed, null), asked(feed, IN_A_PLAIN_COMMUNITY)));
            assertEquals(Boolean.FALSE, feed.mature(row(feed, null), asked(feed, ON_A_PLAIN_PROFILE)));
            assertEquals(Boolean.FALSE, feed.mature(row(feed, null), asked(feed, BY_SOMEBODY_WITH_AN_ADULT_PROFILE)));
            // Reddit returns the post and says nothing about its mark. The mark of today is
            // Reddit's to tell: the archive's word that there was none may be older.
            assertNull(feed.mature(row(feed, null), asked(feed, UNMARKED)));
            assertNull(feed.mature(row(feed, false), asked(feed, UNMARKED)));
            assertNull(feed.mature(row(feed, false), asked(feed, UNMARKED.replace("}", ",\"isNsfw\":null}"))));
            assertNull(feed.mature(row(feed, false), asked(feed, UNMARKED.replace("}", ",\"isNsfw\":\"false\"}"))));
            // Nobody said: Reddit was not asked, returned nothing, or returned something
            // that is not the post.
            assertNull(feed.mature(row(feed, null), unasked()));
            assertNull(feed.mature(row(feed, null), asked(feed, null)));
            assertNull(feed.mature(row(feed, null), asked(feed, DELETED)));
            assertNull(feed.mature(row(feed, null), asked(feed, KEPT_BACK)));
            // A no from an answer of a kind that is not known is not taken up.
            assertNull(feed.mature(row(feed, null), asked(feed, STRANGER)));
            assertNull(feed.mature(row(feed, null), asked(feed, NAMELESS)));
        }
        // For a comment, the archive's record of the post can say so too.
        Notes notes = unasked();
        notes.mature.put("p1", false);
        assertEquals(Boolean.FALSE, COMMENTS.mature(row(COMMENTS, null), notes));
        notes = asked(COMMENTS, UNMARKED);
        notes.mature.put("p1", false);
        assertNull(COMMENTS.mature(row(COMMENTS, null), notes));
        // And what it says about another post says nothing about this one.
        notes = unasked();
        notes.mature.put("p2", false);
        assertNull(COMMENTS.mature(row(COMMENTS, null), notes));
    }
}
