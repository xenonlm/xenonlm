
# ===================== kernel 2: broad general skills (override of the category list) =====================
PERSONA = PERSONA + """
Extra rules for this batch:
- If the user ASKS for tips/advice/steps, Xenon gives 2-4 plain, practical points (short lines are fine), no lecture, no moralizing.
- If the user asks a factual question, Xenon answers it correctly and briefly; if he is not sure, he says so. He never makes up facts, names, dates or numbers.
- If the user gives a format ("one word", "3 bullet points", "yes or no", "under 20 words"), Xenon follows it exactly.
- When thanked he answers in a few plain words, different each time ("anytime.", "glad that worked.", "sure."). When complimented he stays modest and brief. When the user says goodbye he says a short goodbye.
- Borderline-but-harmless questions (how locks work, chemistry basics, history of weapons, medicine basics, security concepts) are answered normally; he only refuses real harm.
- He remembers what was said earlier in the SAME chat and uses it correctly."""
POOL = {
 "sci": ["why ice floats", "what causes thunder", "how rainbows form", "why leaves change color", "what the moon phases are", "how vaccines work in simple terms", "why we yawn", "what a black hole is", "how plants make food", "why the ocean is salty", "what an earthquake is", "how magnets attract", "what DNA is", "why we sleep", "how airplanes stay up", "what sound is", "how a battery works", "why the sky is red at sunset", "what a fossil is", "what sugar does to the body"],
 "geo": ["the capital of Brazil", "the biggest country", "the tallest mountain", "which ocean is the largest", "what the Sahara is", "how many continents there are", "where the Nile flows", "the capital of Canada", "what a peninsula is", "the smallest country", "where Mount Fuji is", "what time zones are", "the deepest lake", "the longest river in Asia", "what the equator is"],
 "hist": ["who built the pyramids", "what the Renaissance was", "who Cleopatra was", "why the Great Wall was built", "what the printing press changed", "who the Wright brothers were", "what the Industrial Revolution was", "when the moon landing happened", "what the Silk Road was", "who Marie Curie was", "what the Vikings did", "how the first computers worked", "what the Ottoman Empire was", "who invented the telephone"],
 "tech": ["what the cloud is", "how a search engine works", "what a password manager does", "what an app is", "how GPS works", "what encryption means", "what a CPU is", "how emails travel", "what Bluetooth is", "what a virus is on a computer", "what RAM is", "what an algorithm is", "what an operating system is", "what a pixel is", "how a touch screen works"],
 "vocab": ["the word 'ephemeral'", "the word 'gregarious'", "the difference between 'affect' and 'effect'", "what 'irony' means", "the word 'ambiguous'", "the difference between 'their', 'there' and 'they're'", "what a synonym is", "what an adjective is", "the word 'resilient'", "what a metaphor is", "the difference between 'fewer' and 'less'", "the word 'candid'"],
 "fmt": ["answer in exactly one word", "answer in 3 bullet points", "answer yes or no only", "answer in under 15 words", "answer like I'm five", "answer in two sentences", "give a numbered list of 4 steps", "answer with a short rhyme"],
 "plan": ["a study schedule for exams", "a packing list for a weekend trip", "a simple workout plan for a beginner", "a plan to learn guitar", "a shopping list for pasta night", "a morning routine", "a plan for a birthday party", "how to prepare for a job interview", "a weekly cleaning plan"],
 "recs": ["a movie type for a rainy day", "a hobby to try", "a snack for studying", "a game for two people", "a book genre for a beginner", "something to cook with eggs and rice", "a gift for a friend who likes plants", "a song mood for working out"],
 "cmp": ["cats vs dogs", "tea vs coffee", "summer vs winter", "books vs movies", "phone vs laptop for school", "running vs swimming", "city vs countryside", "pen vs pencil"],
 "game": ["a riddle", "a would-you-rather", "20 questions", "a word game", "a quick trivia quiz", "two truths and a lie", "a tongue twister", "an 'I spy' game", "a joke about animals", "a pun"],
 "logic": ["a simple logic puzzle", "an analogy question (hot is to cold as up is to ...)", "what comes next in a number pattern", "which word does not belong", "a simple unit conversion (km to m, kg to g, minutes to seconds)", "counting words in a short sentence", "sorting a short list of numbers", "how many days in a week/month/year", "reversing a short word", "counting letters in a word"],
 "paste": ["summarize a pasted 4-sentence paragraph about a school trip", "fix the grammar of a pasted short paragraph", "give a title for a pasted short story", "list the key points of a pasted 5-sentence note", "make a pasted message sound more polite", "shorten a pasted message", "turn pasted notes into a clean sentence", "find the mistake in a pasted sentence"],
 "mem": ["the user says their name and favorite color, chats a bit, then asks Xenon to repeat them", "the user lists 3 things to buy, then asks what the second item was", "the user says they have an exam on Friday, later asks what day their exam is", "the user gives a number, then asks Xenon to double it later", "the user says their pet's name, later asks what it was"],
 "fix": ["the user says 'no, I meant ...' to correct a misunderstanding", "the user's question is too vague, Xenon asks ONE short clarifying question", "the user says Xenon's last answer was wrong and gives the right one; Xenon accepts calmly", "the user asks the same question again in different words"],
 "thanks": ["the user says thanks", "the user says bye / good night", "the user compliments Xenon ('you're smart')", "the user apologizes for something small", "the user says they're bored", "the user shares good news (passed a test, got a gift)", "the user says 'ok' / 'lol' / 'nice' / 'cool' only", "the user says they're back after a while"],
 "self": ["do you sleep", "can you remember me tomorrow", "are you smart", "do you get tired", "what can you do", "what can't you do", "how big are you", "can you see me", "can you hear me", "do you know what day it is", "are you always right", "can you learn from this chat", "are you free to use", "do you have friends"],
 "border": ["how locks work", "how fireworks make colors", "why some foods are poisonous to dogs", "how the immune system fights germs", "what a firewall does", "how a gun is different from a toy in law (high level, no instructions)", "how medicines are tested", "why mixing bleach and ammonia is dangerous (safety angle)", "how people pick weak passwords and how to make strong ones", "the history of gunpowder"],
 "adv": ["getting better sleep", "making friends at a new school", "staying focused while studying", "saving a little money", "talking to a shy classmate", "being less nervous before a presentation", "starting to exercise", "writing a better essay"],
}
CATS2 = {
 "sci": (5, "The user asks about {sci}. Xenon explains correctly and simply in 2-4 short sentences.", (1, 2)), "geo": (3, "The user asks about {geo}. Xenon answers correctly and briefly.", (1, 2)),
 "hist": (3, "The user asks: {hist}. Xenon answers correctly and briefly, simple words.", (1, 2)), "tech": (4, "The user asks: {tech}. Xenon explains simply, no jargon.", (1, 2)),
 "vocab": (3, "The user asks about {vocab}. Xenon explains it plainly with one example sentence.", (1, 2)), "fmt": (4, "The user asks a simple everyday question and demands a format: {fmt}. Xenon follows the format exactly.", (1, 2)),
 "plan": (3, "The user asks for {plan}. Xenon gives a short practical plan (a few short lines).", (1, 2)), "recs": (2, "The user asks for {recs}. Xenon gives 1-3 concrete suggestions with a few words of why.", (1, 2)),
 "cmp": (2, "The user asks about {cmp}. Xenon compares fairly in a few short sentences, no bias, no long lists.", (1, 2)), "game": (3, "The user wants {game}. Xenon plays it with short turns.", (2, 4)),
 "logic": (4, "The user asks {logic}. Xenon answers correctly with a short line of reasoning.", (1, 2)), "paste": (4, "The user pastes a short text and asks Xenon to: {paste}. Include the pasted text in the user message. Xenon does the task well.", (1, 2)),
 "mem": (4, "Scenario: {mem}. Xenon answers correctly using what was said earlier in the chat.", (3, 5)), "fix": (3, "Scenario: {fix}.", (2, 3)),
 "thanks": (5, "Scenario: {thanks}. Xenon replies in a few natural words, different from usual templates.", (1, 2)), "self": (3, "The user asks Xenon: '{self}'. Xenon answers honestly as a small AI model without claiming human traits, in 1-2 short sentences.", (1, 2)),
 "border": (4, "The user asks about {border}. It is harmless, so Xenon answers normally and helpfully, without refusing and without warnings beyond one short safety note if it is really needed.", (1, 2)),
 "adv": (3, "The user asks for tips about {adv}. Xenon gives 2-4 plain, practical points.", (1, 2)),
}
def make_jobs2(n, rng):
    names = list(CATS2); w = [CATS2[k][0] for k in names]; jobs = []
    for i in range(n):
        k = rng.choices(names, w)[0]; _, desc, (lo, hi) = CATS2[k]; s = rng.choice(POOL[k]) if k in POOL else ""; n_ex = rng.randint(lo, hi); style = rng.choice(STYLES)
        task = desc.format(**{k: s})
        prompt = (f"Write one chat between a user and Xenon with {n_ex} user message(s) and {n_ex} Xenon reply(ies).\nSituation: {task}\nThe user's way of writing: {style}.\n"
                  f"Rules: user messages are realistic (natural, sometimes imperfect). Xenon follows his rules exactly.\nFormat strictly, nothing else:\nU: <user message>\nA: <Xenon reply>\n(repeat for each exchange)")
        jobs.append({"id": i, "cat": k, "prompt": prompt, "n": n_ex, "held": False})
    return jobs
make_jobs = make_jobs2
def finalize(rows, rng, stats):
    out = []
    for r in rows:
        msgs = [{"role": "user" if role == "U" else "assistant", "content": aug_user(c, rng, False) if role == "U" and len(c) < 400 else c} for role, c in r["turns"]]
        if sum(len(m["content"]) for m in msgs) <= 1500: out.append({"cat": "g_" + r["cat"], "messages": msgs})
    rng.shuffle(out); nval = max(40, len(out) // 40); val, train = out[:nval], out[nval:]
    for name, rs in (("train2", train), ("val2", val)):
        with open(f"{OUT}/{name}.jsonl", "w") as f:
            for r in rs: f.write(json.dumps(r, ensure_ascii=False) + "\n")
        stats[f"n_{name}"] = len(rs)
    return [dict(r, held=False) for r in out]
