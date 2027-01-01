---
tags: [learning, training-a-small-ai]
order: 7
---
# Do it yourself

> [!summary]
> The whole training in five commands. It takes about 15 minutes on Satira.

Everything is ready in `~/dev/handsfree-training` on `satira`: the scripts, the Python tools and the base model.

**1. Add sentences** to `training/apps.txt` on the Mac. Copy the style of the lines already there.

**2. Copy the files and make the examples**

```bash
rsync -a training/*.py training/*.txt satira:~/dev/handsfree-training/
ssh satira 'cd ~/dev/handsfree-training && .venv/bin/python make_data.py'
```

**3. Train.** It keeps running if you disconnect.

```bash
ssh satira 'cd ~/dev/handsfree-training && nohup .venv/bin/python train.py --out trained > train.log 2>&1 &'
```

**4. Watch it**

```bash
ssh satira 'grep -E "^before|^round|^saved" ~/dev/handsfree-training/train.log; tail -1 ~/dev/handsfree-training/train.log'
```

**5. Give it the exam**

```bash
ssh satira 'cd ~/dev/handsfree-training && .venv/bin/python exam.py trained'
```

Those steps train the **writing** model. Handsfree uses the **comparing** one ([[08 Comparing Instead Of Writing]]), which trains in 2 minutes:

```bash
ssh satira 'cd ~/dev/handsfree-training && .venv/bin/python train_match.py --out matcher && .venv/bin/python match.py matcher'
```

If the practice score is better than before, make the phone version, then ask for a new Handsfree build:

```bash
ssh satira 'cd ~/dev/handsfree-training && .venv/bin/python export_match.py matcher'
```

> [!example] A good first experiment
> Our toy sentence "the clock is wrong" is in the exam, so don't add it. Instead add a new sentence to **Date & time**, for example `the year is not right`. Train again and compare the known-apps score.

> [!warning]
> - Satira also runs the theatre cameras and some bots. `train.py` limits itself to half of the graphics card (`training/train.py:77`). Don't raise that.
> - Look at the practice score while you experiment. Keep the exam for the end.

← [[06 Onto The Phone]] · [[08 Comparing Instead Of Writing]] →
