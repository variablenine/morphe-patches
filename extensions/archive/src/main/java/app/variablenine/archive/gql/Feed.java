package app.variablenine.archive.gql;

import org.json.JSONObject;

import java.util.List;
import java.util.Map;

import app.variablenine.archive.merge.Merger;
import app.variablenine.archive.shift.Thing;

/** One of the lists on a profile: what is asked for, and how its pages are read and written. */
public interface Feed {

    /** Whether the list holds posts. Otherwise comments. */
    boolean posts();

    /**
     * @param variables the variables of the app's request
     * @return whose list is asked for, or null if this is not a list the archive can be
     * merged into (sorted by something else than time, say)
     */
    String user(JSONObject variables);

    /**
     * @param variables the variables of the app's request
     * @return whether the request says that the list is the signed-in person's own. Null if it does not say.
     */
    Boolean own(JSONObject variables);

    /**
     * @param text Reddit's answer
     * @return null to leave the answer alone: Reddit reported an error, or the answer is
     * not built the way this version of the patch knows
     * @throws RuntimeException if the text cannot be read at all
     */
    Page read(String text);

    /** The page for a request that Reddit is not asked, because Reddit's own list has ended. */
    Page none();

    /**
     * @param page   what {@link #read} or {@link #none} returned
     * @param result the merged rows and where the list continues
     * @param notes  what is known about the rows that come from the archive
     * @return the answer for the app
     */
    String write(Page page, Merger.Result<String, Thing> result, Notes notes) throws Exception;

    /** Name of the operation with which the app asks Reddit about things by their ids. */
    String lookupOperation();

    /** The id under which Reddit's server knows that operation's query text. */
    String lookupId();

    /** Variables for that operation. */
    JSONObject lookupVariables(List<Thing> things) throws Exception;

    /**
     * @param text Reddit's answer to the lookup
     * @return what Reddit returned, by id without t1_ or t3_. A thing Reddit did not
     * return is left out. Null if the answer is not an answer to the question.
     */
    Map<String, JSONObject> readLookup(String text) throws Exception;

    /**
     * Whether Reddit keeps a thing from this person in particular, by law or because of
     * their age. Such a thing is not shown from the archive either.
     */
    boolean withheld(Thing thing, Notes notes);

    /**
     * Whether a thing is mature content, as far as anybody said: marked so when the
     * archive saw it or on Reddit today, and for a comment, under a post that is. Where
     * nothing says either way about a comment's post, the answer is yes: this is asked
     * for a person who is not shown such content, and a guess must not show it.
     */
    boolean mature(Thing thing, Notes notes);
}
