"""Documents made of corpus fragments: generate.py CORPUS_DIR SEED COUNT > documents.json"""
import glob
import json
import os
import random
import sys

corpus, seed, count = sys.argv[1], int(sys.argv[2]), int(sys.argv[3])
random.seed(seed)

# Highlighters in Ruby, network reads, the clock, and files that only they can find.
NOT_OURS = ('source-highlighter', 'allow-uri', 'docinfo')
ATTRIBUTES = '''
compat-mode: | attribute-missing: drop | attribute-missing: drop-line | attribute-missing: warn | experimental:
icons: | icons: font | sectnums: | toc: | toc: macro | sectanchors: | sectlinks: | hide-uri-scheme: | idprefix:
idseparator: - | xrefstyle: full | xrefstyle: short | xrefstyle: basic | leveloffset: 1 | partnums: | stem:
table-frame: ends | data-uri: | imagesdir: test/fixtures | hardbreaks: | tabsize: 4 | source-indent: 2
source-language: ruby | source-linenums-option: | noheader: | nofooter: | showtitle: | linkattrs: | sectids!:
fragment: | table-caption!: | listing-caption: Listing | skip-front-matter: | htmlsyntax: xml | docinfo: shared
relfileprefix: ../ | stylesheet: no.css | linkcss!: | favicon: | description: d <x> | nofootnotes: | prewrap!:
source-highlighter: highlightjs | source-highlighter: prettify | doctype: book | author: A B C | max-include-depth: 1
'''
ATTRIBUTES = [':' + a.strip() for line in ATTRIBUTES.strip().split('\n') for a in line.split('|')]


def is_text(file):
    """Asciidoctor fails on a document that includes anything else; we say that it is not readable."""
    try:
        return bool(open(file, encoding='utf-8').read())
    except UnicodeDecodeError:
        return False


INCLUDED = sorted(os.path.basename(f) for f in glob.glob(os.path.join(corpus, '../test/fixtures/*.*')) if is_text(f))
INCLUDED += ['no.adoc', '../../../x.adoc']
SELECTED = ['', 'lines=1..3', 'lines=2;4..', 'tag=snippetA', 'tags=**;*', 'tags=*', 'tags=a;!b', 'tag=no',
            'leveloffset=+1', 'indent=2', 'opts=optional', 'depth=1']
BACKENDS = ['html5', 'docbook5', 'manpage']
IMAGES = ['circle.svg', 'no.svg', 'data:image/svg+xml;base64,PHN2Zz48L3N2Zz4=', 'dot.gif', 'http://x.y/a.svg',
          '{no}.png']
IMAGE_ATTRIBUTES = ['', 'opts=inline', '%interactive', 'Tiger,100,link=self', 'opts=inline,width=10']

sources = []
for file in sorted(glob.glob(os.path.join(corpus, '*.json'))):
    for case in json.load(open(file, encoding='utf-8')):
        if len(case['source']) < 60 and not any(n in line for line in case['source'] for n in NOT_OURS):
            sources.append(case['source'])
lines = [line for source in sources for line in source]


def damage(source):
    for _ in range(random.randint(1, 3)):
        at = random.randint(0, max(0, len(source) - 1))
        how = random.random()
        if how < .3 and source:
            del source[at]
        elif how < .6:
            source.insert(at, random.choice(lines))
        elif how < .8 and source:
            source[at] = source[at][:random.randint(0, len(source[at]))]
        elif source:
            source.insert(at, source[at])
    return source


def insert(doc, line):
    doc.insert(random.randint(0, len(doc)), line)


documents = []
for _ in range(count):
    doc = []
    how = random.random()
    for _ in range(random.randint(1, 4)):
        source = list(random.choice(sources))
        if how < .35:
            start = random.randint(0, len(source))
            source = source[start:random.randint(start, len(source))]
        elif how < .7:
            source = damage(source)
        doc += source + ([''] if random.random() < .6 else [])
    head = random.sample(ATTRIBUTES, random.choice([0, 0, 1, 2, 4]))
    if random.random() < .3:
        authors = ['A B <a@b.c>', 'First M_N Last; Z <z@z.z>', '{foo}']
        head = (['= Doc ' + random.choice(['Title', '{foo}', '<x>', '*b* `c`'])]
                + ([random.choice(authors)] if random.random() < .5 else []) + head)
    if random.random() < .15:
        insert(doc, f'include::test/fixtures/{random.choice(INCLUDED)}[{random.choice(SELECTED)}]')
    if random.random() < .1:
        insert(doc, f'image::{random.choice(IMAGES)}[{random.choice(IMAGE_ATTRIBUTES)}]')
    documents.append({
        'source': '\n'.join(head + doc),
        'safe': random.choice([20, 20, 10, 1, 0]),
        'standalone': random.random() < .4,
        'backend': random.choice(BACKENDS),
        'doctype': random.choice([None, None, None, 'book', 'inline', 'manpage'])})
json.dump(documents, sys.stdout)
