---
tags: [learning, training-a-small-ai]
order: 90
---
# Quiz

> [!summary]
> Five questions. Choose first, then open the answer.

> [!question] Q1: The known-apps score goes 78% → 94%, the practice score 59% → 57%. What is happening?
> - a) The model is getting better at everything
> - b) The model is memorizing
> - c) The learning rate is too small

> [!success]- Answer
> **b)** Only the sentences about known apps improve. See [[05 Learning Or Memorizing]].
> a) is wrong because unseen apps did not improve. c) is wrong because a tiny learning rate would leave both scores almost unchanged.

> [!question] Q2: Why are 30% of the examples "No page for that."?
> - a) To make training faster
> - b) To save graphics memory
> - c) So the model does not open a page for every sentence

> [!success]- Answer
> **c)** A model that never saw "no" as an answer will always choose something. See [[02 Writing Examples]].
> a) and b) are wrong: these examples take time and memory like all others.

> [!question] Q3: What does `-100` in the labels mean?
> - a) Don't grade this token
> - b) This token is wrong
> - c) The model must never write this token

> [!success]- Answer
> **a)** The prompt is read, not written, so it does not count as a mistake. See [[03 One Training Step]].
> b) and c) are wrong: the prompt tokens are perfectly fine, they are just not the model's job.

> [!question] Q4: Why did shuffled page numbers help with new apps?
> - a) Numbers are shorter than names
> - b) The same sentence now has different answers, so the list must be read
> - c) The model is good at maths

> [!success]- Answer
> **b)** Memorizing "sentence → answer" stops working. See [[05 Learning Or Memorizing]].
> a) is true but not the reason. c) has nothing to do with it, because nothing is calculated.

> [!question] Q5: You try ten ideas and keep the one with the best exam score. What is the problem?
> - a) None, that is what the exam is for
> - b) Ten trainings wear out the graphics card
> - c) You chose by the exam, so its score is now too good to trust

> [!success]- Answer
> **c)** With ten tries, one will be lucky on exactly these questions. Choose by the practice score, then take the exam once. See [[04 The Exam]].
> a) is the trap. b) is not a real concern here.

← [[08 Comparing Instead Of Writing]] · [[Learned]] →
