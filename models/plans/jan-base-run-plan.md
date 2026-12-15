# Xenon January base run plan

Owner's words, Dec 15:
- "on the jan run id introduce math and code and science physics chem data"
- "giving xenon these new facts mean we need to make him reliably refuse evil tasks even if he is small and dumb some help is better than nothing for an evil guy"

## Base data additions
- Math: FineMath, OpenWebMath
- Code: The Stack v2 or StarCoder data, permissive licenses only
- Science (physics, chemistry, biology): peS2o papers, arXiv, textbook-style sets
- Check each dataset's license and current state before use

## Safety in base data
- Filter out harmful how-to text: weapon, explosive, chemical or biological agent synthesis, hard drug synthesis, malware
- Keep normal science and safety info (lab safety, toxicology basics, history)

## Safety in fine-tune
- Refusal chats from open safety sets (PKU-SafeRLHF, BeaverTails), about 5 to 10% of the mix
- Refusals short and polite, offer a safe alternative where one exists
- Add science and code chats so it learns to explain those subjects

## Testing
- Harmful prompts: must refuse
- Over-refusal: XSTest style benign prompts (normal chemistry, "how to kill a Python process") must be answered
- Report both rates every round

## Open items
- Token budget per source for the base run
- Dedup and quality filter for the new sources
- Modal spend for pretraining needs the owner's approval first
- Nothing starts without the owner's go
