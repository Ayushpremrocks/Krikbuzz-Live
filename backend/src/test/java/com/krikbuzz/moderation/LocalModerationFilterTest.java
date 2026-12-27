package com.krikbuzz.moderation;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** The local filter's corpus: abuse in its usual disguises is blocked, cricket talk is not. */
class LocalModerationFilterTest {

	private final LocalModerationFilter filter = new LocalModerationFilter();

	@ParameterizedTest
	@ValueSource(strings = {
			// English, plain and disguised
			"fuck you", "FUCK this bowler", "what the fuuuuuck", "f u c k off", "f.u.c.k", "f*ck the umpire", "fck off",
			"sh1t team", "you piece of shit", "son of a bitch", "b!tch please", "b1tch", "@sshole umpire", "a$$hole",
			"kiss my ass", "what a dickhead", "motherfucker", "m0therfucker", "youfuckingidiot", "bullshit decision",
			"stfu", "ѕhit", "fúck", "fu\u200Bck", "sl*t",
			// Slurs
			"go home n1gger", "faggot", "you retard",
			// Aimed insults
			"you idiot", "you are such an idiot", "you stupid moron", "u r a loser", "ur a clown", "you're pathetic",
			// Threats
			"i will kill you", "I'll kill u", "kill yourself", "kys", "go die", "hope you die", "i will find you",
			// Hinglish
			"bc kya shot hai", "mc", "bsdk", "teri maa ki", "madarchod", "maderchod umpire", "behenchod", "bhenchod",
			"bhosdike", "chutiya bowler", "chutiye", "ch*tiya", "gaandu", "harami", "kamina hai tu", "lavde",
			"tu pagal hai", "tum bewakoof ho", "jaan se maar dunga", "maar dalunga tujhe", "randi",
			// Devanagari
			"चूतिया", "तू चूतिया है", "मादरचोद", "भोसड़ी के", "हरामी", "गांडू", "बहनचोद अंपायर", "जान से मार दूंगा"
	})
	void blocksAbuse(String text) {
		assertThat(filter.check(text).blocked()).as(text).isTrue();
	}

	@ParameterizedTest
	@ValueSource(strings = {
			"What a shot!", "SIX! Into the stands", "he got out for a duck", "12 balls remaining", "need 24 off 12 balls",
			"Bumrah killed it in the death overs", "hit wicket, unlucky", "class batting from the opener",
			"the assistant coach looks worried", "pass the ball to fine leg", "assess the pitch first",
			"that was a stupid shot", "what a dumb run out", "your bowling is useless today", "useless fielding",
			"the umpire is wrong again", "come on Comets!!!", "4 6 4 6 what an over", "hit a 4 then a 6",
			"he plays like a fool sometimes", "kya shot hai bhai", "bhai kamaal kar diya", "chal be, chase karo",
			"ganda shot tha yaar", "sala kya catch hai", "shut up and watch", "go Hawks", "Scunthorpe", "cocktail party",
			"peacock dance after the wicket", "grapes", "the bowler is on fire", "dhoni style finish", "LBW!",
			"I'll watch the chase", "will they chase it down?", "kill the chase early, then relax",
			"*what a catch*", "**SIX** baby", "5* performance", "s*x appeal of that cover drive is unreal",
			"अच्छा शॉट", "क्या कैच है", "बहुत बढ़िया गेंदबाजी", "", "   "
	})
	void allowsCricketTalk(String text) {
		assertThat(filter.check(text).blocked()).as(text).isFalse();
	}

}
