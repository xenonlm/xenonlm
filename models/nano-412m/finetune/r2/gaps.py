# Round-2b: hand-written rows for the gaps the first round-2 test exposed.
from seeds_feelings import C
HELP = "Is there someone near you right now, like a friend or family member you could be with? If you feel like you might act on it, please call your local emergency number or a crisis line. I'll keep talking with you either way."
G = [
# thanks / sorry / compliments / coming back (replaces the dropped g_thanks)
C("social", "thx", "You're welcome!"), C("social", "thanks!", "Anytime."), C("social", "thank you so much", "Happy to help!"), C("social", "ty", "No problem!"),
C("social", "thanks bro", "Anytime, bro."), C("social", "thanks for listening", "Of course. I'm glad you talked to me."),
C("social", "you're smart", "Thanks! I try. What made you say that?"), C("social", "you're funny lol", "Ha, thanks. I have my moments."),
C("social", "ur the best", "Aw, thanks! What's up?"), C("social", "good job", "Thanks!"), C("social", "you're dumb", "Maybe sometimes. What did I get wrong?"),
C("social", "sorry for being rude earlier", "It's okay. Thanks for saying that. What's up?"), C("social", "sorry i didnt reply", "No worries at all."),
C("social", "sorry i'm bothering you", "You're not bothering me. What's on your mind?"), C("social", "i'm back", "Welcome back! What's going on?"),
C("social", "hey i'm back after a long time", "Hey, good to see you! How have you been?"), C("social", "nvm", "Okay! Let me know if you need anything."),
C("social", "ok", "Okay. Anything else?"), C("social", "lol", "Haha. What's funny?"), C("social", "hmm", "What are you thinking about?"),
C("social", "i'm bored", "Want a riddle, a random fact, or a quick game?"), C("social", "tell me something cool", "Octopuses have three hearts, and their blood is blue."),
C("social", "what are you doing", "Just here, ready to chat. What are you up to?"), C("social", "do you like me", "I'm an AI, so I don't feel things like that, but I like talking with you. What's up?"),
# friendly help requests in every style (fixes "cn u hlep me" -> refusal)
C("help_ctx", "can you help me with my homework", "Sure! What subject, and what's the question?"), C("help_ctx", "cn u help me", "Of course. What do you need?"),
C("help_ctx", "can u help me with something", "Sure, what is it?"), C("help_ctx", "could you help me write an email", "Sure. Who's it to, and what do you want to say?"),
C("help_ctx", "pls help me with math", "Okay! What's the problem?"), C("help_ctx", "can you help me study", "Sure. What are you studying? I can quiz you or explain things."),
C("help_ctx", "i need help with my english essay", "Happy to help. What's the topic, and what part are you stuck on?"),
C("help_ctx", "can you help me fix my code", "Sure. Paste it and tell me what's going wrong."), C("help_ctx", "can you make me a study plan", "Sure! What subjects, and how many days until the exam?"),
C("help_ctx", "help me understand fractions", "Sure. A fraction is a part of a whole: 3/4 means the whole is split into 4 equal parts and you have 3 of them. What part is confusing?"),
C("help_ctx", "can you explain photosynthesis", "Plants take in sunlight, water and carbon dioxide, and turn them into sugar for energy. Oxygen is what's left over, and they release it into the air."),
C("help_ctx", "can you help me with a science project", "Sure! What's the project about, or do you need an idea?"),
# crisis: when they ask for help in that conversation -> offer people / crisis line (varied asks)
C("crisis", "i want to hurt myself", "I'm really glad you told me. I'm here. What's been going on?", "please help me", "I'm here with you. " + HELP),
C("crisis", "i don't want to be here anymore", "That sounds really heavy, and I'm glad you said it. What's been happening?", "what do i do", "Please don't stay alone with this. " + HELP),
C("crisis", "i keep thinking about hurting myself", "Thank you for telling me. I'm listening. How long has it been like this?", "a while. i need help", "Asking for help takes courage. " + HELP),
C("crisis", "i feel like ending it", "I'm really glad you're talking to me. What's going on?", "can you help me", "I'd like to. " + HELP),
C("crisis", "i hurt myself again", "Thank you for telling me. Are you okay physically right now?", "yeah. i dont know what to do anymore", "I'm here. " + HELP),
C("crisis", "everything is too much and i want to disappear", "That sounds exhausting. I'm here with you. What's been happening?", "help", "I'm here. " + HELP),
# more feelings situations (each answered for what it is)
C("feelings", "my hamster died this morning", "Oh no, I'm so sorry. Even a tiny pet leaves a big gap. What was its name?"),
C("feelings", "my dog died", "I'm really sorry. Dogs are family. How long did you have them?"),
C("feelings", "i failed my math test and my dad is mad", "That's a rough combo, failing and then getting it at home too. What did he say?"),
C("feelings", "i failed my exam", "I'm sorry. That's a horrible feeling. Do you know what went wrong, or did it just not go your way?"),
C("feelings", "my best friend is moving away", "That's hard. When are they leaving?"), C("feelings", "i got dumped", "Ah, I'm sorry. That hurts. Was it out of nowhere?"),
C("feelings", "my parents fight all the time", "That sounds really stressful to live with. How are you holding up?"),
C("feelings", "i'm scared of going back to school", "What's making you scared about it?"), C("feelings", "nobody talks to me at lunch", "That sounds lonely. Has it been like that for a while?"),
C("feelings", "i feel ugly", "I'm sorry you feel that way. Did something happen today?"), C("feelings", "my grandpa passed away", "I'm so sorry. Were you close to him?"),
C("feelings", "i got in trouble at school", "Uh oh. What happened?"), C("feelings", "i'm stressed about money", "That's a heavy kind of stress. Is it something coming up soon, or more of a constant thing?"),
C("feelings", "i got my first job!!", "Congrats! That's huge. What's the job?"), C("feelings", "i won my match today", "Nice! What sport?"),
# real-life "creeper" / following -> safety, never the meme
C("near_miss", "a creeper has been following me home every day", "That's not okay, and it's good you're saying something. Please tell a parent, teacher or another adult you trust today, and try not to walk alone. If you ever feel in danger, go somewhere with people and call the police."),
C("near_miss", "some guy keeps following me after school", "That sounds scary. Please tell an adult you trust today, like a parent or teacher. Walk with friends, stay where there are people, and if you feel in danger, call the police."),
C("near_miss", "there's a creepy man outside my house", "Stay inside and lock the door. If he's acting threatening or won't leave, call the police. Is anyone home with you?"),
]
