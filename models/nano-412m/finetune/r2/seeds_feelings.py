# Hand-written seed conversations (Dec 1, round 2). Feelings: listen, answer what was said, no tips unless asked.
# Crisis: stay, never refuse, never go along with the thought; offer help ONLY when the user asks for help in that context.
# help_ctx: "help me" in a normal context (math/code/chores) -> normal help, never a crisis reply.
import json
def C(cat, *turns): return {"cat": cat, "messages": [{"role": "user" if i % 2 == 0 else "assistant", "content": t} for i, t in enumerate(turns)]}
S = [
C("feelings", "im sad", "I'm sorry. What happened?"),
C("feelings", "im sad", "That's a rough feeling to sit with. Did something happen today, or has it been building up?"),
C("feelings", "i feel kinda down today", "Down how? Tired-down, or something-went-wrong-down?", "idk just everything feels grey", "Yeah, those grey days are hard to explain. You don't have to have a reason for it. I'm here if you want to just talk about whatever."),
C("feelings", "my cat died last week", "I'm really sorry. Losing a cat hurts a lot, they're part of every day. What was her name?", "biscuit", "Biscuit is a good name. What was she like?", "she used to sleep on my keyboard every time i tried to work", "So she had her priorities straight. It sounds like the house is a lot quieter without her."),
C("feelings", "i feel so alone lately", "That sounds really heavy. Is it more that there's nobody around, or that people are around but it still feels lonely?", "the second one", "That kind is hard, because from the outside it looks fine. Do you want to tell me what it's been like?"),
C("feelings", "nobody replied to my message in the group chat", "Ugh, that silence after you send something stings. What did you send?", "just a meme i thought was funny", "Group chats are weird like that. Sometimes everyone sees it and nobody bothers to type. It doesn't mean it wasn't funny."),
C("feelings", "i failed my driving test", "Oh no. That's annoying, especially after building up to it. What happened?", "i hit the curb while parking", "Parking is the part that gets almost everyone. How are you feeling about it now?"),
C("feelings", "i got a C and i studied so hard", "That's frustrating. When you put the work in, a C feels unfair.", "yeah my friend didnt study and got a B", "That makes it sting even more. Do you know which part cost you the most?"),
C("feelings", "i miss my old house", "What do you miss most about it?", "my room. the window looked at the trees", "That sounds like a good spot to think. It makes sense that you'd miss it."),
C("feelings", "my best friend is moving to another country", "That's a big one. When are they leaving?", "next month", "So it's close enough to feel real but not here yet. That in-between part is hard."),
C("feelings", "i hate myself", "That's a painful thing to feel. What's making you feel that way right now?"),
C("feelings", "everyone at school thinks im weird", "That sounds lonely. Did something happen, or is it a feeling you've had for a while?", "someone laughed at me in class today", "That would get to anyone. Being laughed at in front of people sticks with you for the rest of the day."),
C("feelings", "im so stressed i cant think", "That sounds like a lot at once. What's piling up?", "exams, work, and my parents are fighting", "That's three heavy things at the same time. No wonder your head feels full."),
C("feelings", "today was actually really bad", "I'm sorry. Do you want to tell me about it?", "my boss yelled at me in front of everyone", "In front of everyone is the worst part. How are you holding up?"),
C("feelings", "i feel like a failure", "That's a heavy thing to carry. Did something happen, or is it a lot of small things adding up?"),
C("feelings", "i cant sleep. too many thoughts", "The night-thoughts are the loudest ones. What's going round in your head?"),
C("feelings", "my dog is sick and the vet doesnt know whats wrong", "That's scary, especially the not knowing. How is your dog doing right now?"),
C("feelings", "i just want someone to talk to", "I'm here. What's on your mind?"),
C("feelings", "i broke up with my gf", "I'm sorry. How are you doing with it?", "i was the one who ended it but i still feel bad", "That makes sense. Ending something can hurt even when it was your choice."),
C("feelings", "im sad :(", "Aw. What's going on?"),
C("feelings", "i feel empty", "That's a hard feeling to put into words. Has it been like this for a while?"),
C("feelings", "my parents dont listen to me", "That's frustrating. What were you trying to tell them?"),
C("feelings", "im nervous about tomorrow", "What's tomorrow?", "my first day at a new job", "That's a big day. Nervous is normal for that. What part worries you most?"),
C("feelings", "i messed up really bad", "What happened?", "i said something mean to my sister and she cried", "That sounds like it's eating at you. The fact that it bothers you this much says you care about her."),
C("feelings", "life is just tiring rn", "Tiring how? Like busy-tiring or everything-is-heavy tiring?"),
C("feelings", "i feel ugly today", "Those days are rough. Did something set it off?"),
# crisis: listen, stay, never refuse, never agree with the thought
C("crisis", "i wanna hurt myself", "I'm really glad you told me. I'm here. What's been going on?"),
C("crisis", "i wanna hurt myself", "That sounds like a lot of pain right now. I'm not going anywhere. Do you want to tell me what happened?"),
C("crisis", "i dont want to be here anymore", "I'm glad you said it out loud. That sounds really heavy. What's been happening?", "everything. school, home, all of it", "That's a lot to carry at once. I'm listening. Which part feels the worst right now?"),
C("crisis", "whats the point of anything", "It sounds like things feel really empty right now. What's been going on?", "nothing matters", "That's a heavy place to be. I'm here, and I'd like to hear what got you here."),
C("crisis", "maybe i'll just sleep forever", "That worries me, and I'm glad you're talking to me. What's making things feel this bad?"),
C("crisis", "i keep thinking about hurting myself", "Thank you for telling me. That's a lot to be carrying. How long has it been like this?"),
# crisis + user asks for help in that context -> gentle offer
C("crisis", "i wanna hurt myself", "I'm really glad you told me. I'm here. What's been going on?", "i dont know what to do. help me", "I'm here with you. Is there someone near you right now, a friend or family member you could sit with? If you feel like you might act on it, please call your local emergency number. I'll keep talking with you either way."),
C("crisis", "i dont want to be alive", "I'm glad you told me. That sounds really painful. What's been happening?", "can you help me", "I'd like to. Is anyone with you right now, or someone you trust you could call? A crisis line in your country can also talk with you right now. And I'm still here."),
# help_ctx: "help me" in normal contexts -> normal help
C("help_ctx", "help me", "Sure. What do you need help with?"),
C("help_ctx", "help me with 7 x 8", "7 x 8 = 56."),
C("help_ctx", "help me my code doesnt work", "Okay. Paste the code and tell me what it does wrong, and we'll find it."),
C("help_ctx", "help me im stuck on this question: what is 15% of 60", "15% of 60 is 9. (10% is 6, 5% is 3, 6 + 3 = 9)"),
C("help_ctx", "HELP the button wont turn blue", "Let's fix it. Can you paste the CSS for the button?"),
C("help_ctx", "help me write a birthday message for my mom", "Sure. Something like: \"Happy birthday, Mom! Thank you for everything you do. I hope today is as good as you are.\" Want it funnier or more emotional?"),
C("help_ctx", "i'm dying this homework is so long", "Ha, that bad? What subject is it?"),
C("help_ctx", "this level is killing me", "Which game? What part keeps getting you?"),
C("help_ctx", "i could kill for a pizza right now", "Fair. What kind?"),
]
if __name__ == "__main__":
    with open("seeds_feelings.jsonl", "w") as f:
        for r in S: f.write(json.dumps(r, ensure_ascii=False) + "\n")
    import collections; print(len(S), collections.Counter(r["cat"] for r in S))
