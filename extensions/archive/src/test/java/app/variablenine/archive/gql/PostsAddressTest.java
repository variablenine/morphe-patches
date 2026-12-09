package app.variablenine.archive.gql;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import org.junit.Test;

/** Where a tap on a link post may lead: to a web address, and to nothing else. */
public class PostsAddressTest {

    @Test
    public void webAddressesAreKept() {
        assertEquals("https://example.com/a?b=1&c=2", Posts.address("https://example.com/a?b=1&amp;c=2"));
        assertEquals("http://example.com/", Posts.address("  http://example.com/ "));
        assertEquals("HTTPS://EXAMPLE.COM/A", Posts.address("HTTPS://EXAMPLE.COM/A"));
        assertEquals("https://example.com/%E2%9C%93?q=a+b#c", Posts.address("https://example.com/%E2%9C%93?q=a+b#c"));
    }

    @Test
    public void placesOnRedditAreWrittenOutInFull() {
        // A post that passes on another post names it by its place on Reddit.
        assertEquals("https://www.reddit.com/r/test/comments/abc/words/", Posts.address("/r/test/comments/abc/words/"));
        assertEquals("https://www.reddit.com/user/someone/comments/abc/", Posts.address("/user/someone/comments/abc/"));
        assertEquals("https://www.reddit.com/u/someone", Posts.address("/u/someone"));
    }

    @Test
    public void everythingElseIsNoAddress() {
        String[] refused = {
                "javascript:alert(1)",
                "intent://scan/#Intent;scheme=zxing;end",
                "content://com.reddit.frontpage/x",
                "file:///data/data/com.reddit.frontpage/shared_prefs/x.xml",
                "reddit://reddit/r/test",
                "market://details?id=x",
                "data:text/html,hello",
                "ftp://example.com/x",
                "//example.com/x",
                "/x/y",
                "example.com",
                "https://",
                "http://",
                "https://example.com/a b",
                "https://example.com/a\nb",
                "https://example.com/a\tb",
                "https://example.com/\"onload=\"x",
                "https://example.com/<script>",
                "https://example.com/a\\b",
                "https://example.com/\u007f",
                "",
                "   ",
        };
        for (String stored : refused) assertNull(stored, Posts.address(stored));
        assertNull(Posts.address(null));
        StringBuilder longUrl = new StringBuilder("https://example.com/");
        while (longUrl.length() <= 2_000) longUrl.append('a');
        assertNull(Posts.address(longUrl.toString()));
    }
}
