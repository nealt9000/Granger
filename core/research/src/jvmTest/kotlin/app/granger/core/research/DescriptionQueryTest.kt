package app.granger.core.research

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class DescriptionQueryTest {
    private fun stripped(query: String, rest: String) =
        assertThat(DescriptionQuery.forMeaning(query)).isEqualTo(rest)

    private fun kept(query: String) = stripped(query, query)

    @Test fun englishOpeningsComeOff() {
        stripped("book about boy never growing up", "boy never growing up")
        stripped("a novel about a whaling captain's revenge", "a whaling captain's revenge")
        stripped("The story about two cities in revolution", "two cities in revolution")
        stripped("A Tale About a girl who falls down a rabbit hole", "a girl who falls down a rabbit hole")
        stripped("play about a Danish prince and his father's ghost", "a Danish prince and his father's ghost")
        stripped("an poem about an ancient sailor", "an ancient sailor")
        stripped("stories about sailors lost at sea", "sailors lost at sea")
        stripped("I'm looking for a book about a secret garden", "a secret garden")
        stripped("I’m looking for a novel about a secret garden", "a secret garden")
        stripped("looking for the book about a secret garden", "a secret garden")
    }

    @Test fun spanishOpeningsComeOff() {
        stripped("libro sobre un niño que no quiere crecer", "un niño que no quiere crecer")
        stripped("un libro sobre un niño que no quiere crecer", "un niño que no quiere crecer")
        stripped("la novela acerca de un caballero que pierde el juicio", "un caballero que pierde el juicio")
        stripped("un cuento de una niña perdida en el bosque", "una niña perdida en el bosque")
        stripped("una obra de teatro sobre dos amantes enemistados", "dos amantes enemistados")
        stripped("un cuento de hadas sobre una rana encantada", "una rana encantada")
        stripped("Busco una novela de piratas y tesoros", "piratas y tesoros")
        stripped("estoy buscando un libro sobre la guerra civil", "la guerra civil")
    }

    @Test fun otherPhrasingIsKept() {
        kept("boy who never grows up")
        kept("The Book of Kells")
        kept("the story of my life")
        kept("what is the book about a boy who flies")
        kept("books by Mark Twain about the river")
        kept("el libro de la selva")
        kept("la obra de arte más famosa")
        kept("un cuento de hadas muy antiguo")
        kept("una obra de teatro famosa")
    }

    @Test fun oneWordLeftIsKept() {
        kept("book about whales")
        kept("a story about the sea")
        kept("un libro sobre ballenas")
    }

    @Test fun anOpeningAloneIsKept() {
        kept("book")
        kept("story")
        kept("book about")
        kept("a novel about ")
        kept("I'm looking for a book about")
        kept("un libro sobre")
        kept("busco una novela de")
    }

    @Test fun quotedWordsAreKept() {
        kept("\"a book about a boy who flies\"")
        kept("“story about a boy who flies”")
        kept("«un libro sobre un niño que vuela»")
        stripped("a book about \"the boy who flies\"", "\"the boy who flies\"")
    }
}
