package io.github.jdreioe.wingmate.domain.obf

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class SmartGrammarTest {
    @Test
    fun verbAlternativesKeepSelectionOrderWithoutRepeatingIdenticalForms() {
        assertEquals(listOf("eats", "ate", "eating", "eaten"), inflectedForms("eat", WordType.Verb, "en-US"))
        assertEquals(listOf("plays", "played", "playing"), inflectedForms("play", WordType.Verb, "en"))
        assertEquals(listOf("stops", "stopped", "stopping"), inflectedForms("stop", WordType.Verb, "en"))
        assertEquals(listOf("tries", "tried", "trying"), inflectedForms("try", WordType.Verb, "en"))
        assertEquals(listOf("makes", "made", "making"), inflectedForms("make", WordType.Verb, "en"))
        assertEquals(listOf("puts", "putting"), inflectedForms("put", WordType.Verb, "en"))
    }

    @Test
    fun danishCoreVerbsIncludeBothWeakClassesAndIrregulars() {
        assertEquals(listOf("går", "gik", "gået"), inflectedForms("gå", WordType.Verb, "da-DK"))
        assertEquals(listOf("spiser", "spiste", "spist"), inflectedForms("spise", WordType.Verb, "da"))
        assertEquals(listOf("leger", "legede", "leget"), inflectedForms("lege", WordType.Verb, "da"))
        assertEquals(listOf("ser", "så", "set"), inflectedForms("se", WordType.Verb, "da"))
        assertEquals(listOf("har", "havde", "haft"), inflectedForms("have", WordType.Verb, "da"))
    }

    @Test
    fun talkingAndThinkingButtonsOfferRegularAndIrregularForms() {
        assertEquals(listOf("prefers", "preferred", "preferring"), inflectedForms("prefer", WordType.Verb, "en"))
        assertEquals(listOf("forgets", "forgot", "forgetting", "forgotten"), inflectedForms("forget", WordType.Verb, "en"))
        assertEquals(listOf("agrees", "agreed", "agreeing"), inflectedForms("agree", WordType.Verb, "en"))
        assertEquals(listOf("spørger", "spurgte", "spurgt"), inflectedForms("spørge", WordType.Verb, "da"))
        assertEquals(listOf("gentager", "gentog", "gentaget"), inflectedForms("gentage", WordType.Verb, "da"))
        assertEquals(listOf("glemmer", "glemte", "glemt"), inflectedForms("glemme", WordType.Verb, "da"))
        assertEquals("understands", agreeVerb("understand", "she", "en"))
        assertEquals("forstår", agreeVerb("forstå", "jeg", "da"))
        assertEquals("forstå", agreeVerb("forstå", "kan", "da"))
    }

    @Test
    fun dictionaryVerbsWorkOnStarterAndCustomScreens() {
        assertEquals(listOf("drives", "drove", "driving", "driven"), inflectedForms("drive", WordType.Verb, "en"))
        assertEquals(listOf("Panics", "Panicked", "Panicking"), inflectedForms("Panic", WordType.Verb, "en-US"))
        assertEquals(listOf("ØVER", "ØVEDE", "ØVET"), inflectedForms("ØVE", WordType.Verb, "da"))
        assertEquals(listOf("lægger", "lagde", "lagt"), inflectedForms("lægge", WordType.Verb, "da"))
        assertEquals(
            listOf("ansigtsmaler", "ansigtsmalede", "ansigtsmalet"),
            inflectedForms("ansigtsmale", WordType.Verb, "da"),
        )
        assertEquals("drives", agreeVerb("drive", "she", "en"))
        assertEquals("ved", agreeVerb("vide", "jeg", "da"))
        assertEquals("øve", agreeVerb("øve", "skal", "da"))
    }

    @Test
    fun conflictingSensesDoNotRewriteTheChosenTenseOrModal() {
        assertEquals(listOf("lies", "lying"), inflectedForms("lie", WordType.Verb, "en"))
        for (word in listOf("can", "will", "must", "saw", "found", "bleeding", "driv")) {
            assertEquals(word, agreeVerb(word, "she", "en"))
            assertTrue(inflectedForms(word, WordType.Verb, "en").isEmpty())
        }
        for (word in listOf("så", "bløder", "stop", "kan", "skal", "vil")) {
            assertEquals(word, agreeVerb(word, "jeg", "da"))
            assertTrue(inflectedForms(word, WordType.Verb, "da").isEmpty())
        }
    }

    @Test
    fun agreementUsesOnlyAnImmediateSubjectAndRespectsModals() {
        assertEquals("goes", agreeVerb("go", "he", "en"))
        assertEquals("go", agreeVerb("go", "they", "en"))
        assertEquals("has", agreeVerb("have", "She", "en"))
        assertEquals("am", agreeVerb("be", "I", "en"))
        assertEquals("are", agreeVerb("is", "we", "en"))
        assertEquals("can", agreeVerb("can", "he", "en"))
        assertEquals("går", agreeVerb("gå", "Jeg", "DA_dk"))
        assertEquals("ser", agreeVerb("se", "vi", "da"))
        assertEquals("har", agreeVerb("have", "du", "da"))
        for (previous in listOf("vil", "kan", "skal", "må", "at", "mig", null)) {
            assertEquals("gå", agreeVerb("gå", previous, "da"))
        }
        assertEquals("eat", agreeVerb("eat", "can", "en"))
        assertEquals("went", agreeVerb("went", "he", "en"))
        assertEquals("running", agreeVerb("running", "he", "en"))
    }

    @Test
    fun nounFormsRespectPluralSpellingAndDanishDefiniteGender() {
        assertEquals(listOf("children", "child's"), inflectedForms("child", WordType.Noun, "en"))
        assertEquals(listOf("babies", "baby's"), inflectedForms("baby", WordType.Noun, "en"))
        assertEquals(listOf("buses", "bus's"), inflectedForms("bus", WordType.Noun, "en"))
        assertEquals(listOf("bogen", "bøger", "bogs"), inflectedForms("bog", WordType.Noun, "da"))
        assertEquals(listOf("pigen", "piger", "piges"), inflectedForms("pige", WordType.Noun, "da"))
        assertEquals(listOf("huset", "huse", "hus'"), inflectedForms("hus", WordType.Noun, "da"))
        assertEquals(listOf("æblet", "æbler", "æbles"), inflectedForms("æble", WordType.Noun, "da"))
        assertEquals(listOf("katten", "katte", "kats"), inflectedForms("kat", WordType.Noun, "da"))
        assertEquals(listOf("stolen", "stole", "stols"), inflectedForms("stol", WordType.Noun, "da"))
        assertEquals(listOf("glasset", "glas'"), inflectedForms("glas", WordType.Noun, "da"))
        assertEquals(listOf("barnet", "børn", "barns"), inflectedForms("barn", WordType.Noun, "da"))
    }

    @Test
    fun nounChoicesRespectTheSelectedNumberAndCountability() {
        assertEquals(listOf("people", "person's"), inflectedForms("person", WordType.Noun, "en"))
        assertEquals(listOf("crises", "crisis's"), inflectedForms("crisis", WordType.Noun, "en"))
        assertEquals(listOf("knives'"), inflectedForms("knives", WordType.Noun, "en"))
        assertEquals(listOf("shoes'"), inflectedForms("shoes", WordType.Noun, "en"))
        assertEquals(listOf("children's"), inflectedForms("children", WordType.Noun, "en"))
        assertEquals(listOf("milk's"), inflectedForms("milk", WordType.Noun, "en"))
        assertEquals(listOf("børnene", "børns"), inflectedForms("børn", WordType.Noun, "da"))
        assertEquals(listOf("tænderne", "tænders"), inflectedForms("tænder", WordType.Noun, "da"))
        assertTrue(inflectedForms("blorf", WordType.Noun, "en").isEmpty())
    }

    @Test
    fun danishNounsWithIdenticalSingularAndPluralOfferBothDefiniteForms() {
        assertEquals(listOf("skoen", "skoene", "skos"), inflectedForms("sko", WordType.Noun, "da"))
        assertEquals(listOf("ægget", "æggene", "ægs"), inflectedForms("æg", WordType.Noun, "da"))
        assertEquals(listOf("toget", "togene", "togs"), inflectedForms("tog", WordType.Noun, "da"))
        // The plant and the berry agree only in the plural.
        assertEquals(listOf("jordbærrene", "jordbærs"), inflectedForms("jordbær", WordType.Noun, "da"))
        assertEquals(listOf("spaghettien", "spaghettis"), inflectedForms("spaghetti", WordType.Noun, "da"))
    }

    @Test
    fun danishNounsUseTheRecordedStemAndEverydayMeaning() {
        assertEquals(listOf("musikken", "musiks"), inflectedForms("musik", WordType.Noun, "da"))
        assertEquals(listOf("spillet", "spillene", "spils"), inflectedForms("spil", WordType.Noun, "da"))
        assertEquals(listOf("puslespillet", "puslespillene", "puslespils"), inflectedForms("puslespil", WordType.Noun, "da"))
        assertEquals(listOf("vandet", "vands"), inflectedForms("vand", WordType.Noun, "da"))
        assertEquals(listOf("moren", "mødre", "mors"), inflectedForms("mor", WordType.Noun, "da"))
        assertEquals(listOf("Cyklen", "Cykler", "Cykels"), inflectedForms("Cykel", WordType.Noun, "da-DK"))
        assertEquals(listOf("dagsplanen", "dagsplaner", "dagsplans"), inflectedForms("dagsplan", WordType.Noun, "da"))
        // Both a frog and a seed on the starter Screens. No shared definite or plural form.
        assertTrue(inflectedForms("frø", WordType.Noun, "da").isEmpty())
    }

    @Test
    fun descriptorIsBroaderThanAdjectiveOnStarterScreens() {
        assertEquals(listOf("bigger", "biggest"), inflectedForms("big", WordType.Descriptor, "en"))
        assertEquals(listOf("happier", "happiest"), inflectedForms("happy", WordType.Descriptor, "en"))
        assertEquals(listOf("better", "best"), inflectedForms("good", WordType.Descriptor, "en"))
        assertEquals(listOf("hurtigere", "hurtigst"), inflectedForms("hurtig", WordType.Descriptor, "da"))
        assertEquals(listOf("gladere", "gladest"), inflectedForms("glad", WordType.Descriptor, "da"))
        assertEquals(listOf("større", "størst"), inflectedForms("stor", WordType.Descriptor, "da"))
        assertEquals(listOf("bedre", "bedst"), inflectedForms("godt", WordType.Descriptor, "da"))
        assertTrue(inflectedForms("again", WordType.Descriptor, "en").isEmpty())
        assertTrue(inflectedForms("nu", WordType.Descriptor, "da").isEmpty())
    }

    @Test
    fun comparisonChoicesKeepEachDegreeTogether() {
        assertEquals(listOf("friendlier", "friendliest"), inflectedForms("friendly", WordType.Descriptor, "en"))
        assertEquals(listOf("worse", "worst"), inflectedForms("bad", WordType.Descriptor, "en"))
        assertEquals(listOf("More tired", "Most tired"), inflectedForms("Tired", WordType.Descriptor, "en"))
        assertEquals(listOf("langsommere", "langsomst"), inflectedForms("langsom", WordType.Descriptor, "da"))
        assertEquals(listOf("dyrere", "dyrest"), inflectedForms("dyrt", WordType.Descriptor, "da"))
        assertEquals(listOf("mere bange", "mest bange"), inflectedForms("bange", WordType.Descriptor, "da"))
    }

    @Test
    fun directionsOrdinalsAndExistingComparisonsStayLiteral() {
        for (word in listOf("very", "left", "right", "better", "biggest")) {
            assertTrue(inflectedForms(word, WordType.Descriptor, "en").isEmpty())
        }
        for (word in listOf("første", "højre", "venstre", "bedre", "flest", "værst")) {
            assertTrue(inflectedForms(word, WordType.Descriptor, "da").isEmpty())
        }
    }

    @Test
    fun preservesCaseAndUsesTheSelectedWordType() {
        assertEquals(listOf("Går", "Gik", "Gået"), inflectedForms("Gå", WordType.Verb, "da"))
        assertEquals("GOES", agreeVerb("GO", "HE", "en"))
        assertEquals(listOf("drinks", "drink's"), inflectedForms("drink", WordType.Noun, "en"))
        assertEquals(listOf("drinks", "drank", "drinking", "drunk"), inflectedForms("drink", WordType.Verb, "en"))
    }

    @Test
    fun leavesUnsupportedSelectionsAlone() {
        for (word in listOf("", " go", "go home", "go!", "123", "iOS")) {
            assertTrue(inflectedForms(word, WordType.Verb, "en").isEmpty())
            assertEquals(word, agreeVerb(word, "she", "en"))
        }
        for (locale in listOf(null, "de-DE", "")) {
            assertTrue(inflectedForms("go", WordType.Verb, locale).isEmpty())
            assertEquals("go", agreeVerb("go", "he", locale))
        }
        assertTrue(inflectedForms("go", null, "en").isEmpty())
        assertTrue(inflectedForms("hej", WordType.Social, "da").isEmpty())
        assertTrue(inflectedForms("ukendtord", WordType.Noun, "da").isEmpty())
        assertEquals("kan lide", agreeVerb("kan lide", "jeg", "da"))
    }
}
