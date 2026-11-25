"""Documents with source code to highlight: highlight.py SEED COUNT, printed as a JSON array."""
import json
import random
import sys

random.seed(int(sys.argv[1]))
CODE={'java':['public class A {','  int x = 1; // <1>','  String s = "a<b&c"; // <2> <3>','}','','/* <.> */ f(); <4>'],
'ruby':['# c','require "x" # <1>','puts :a # <2>','  <3>'],
'xml':['<a b="c">','  <d/> <!--1-->','</a><!--2--><!--3-->'],
'bash':['$ ls -l \\','echo "$X" # <1>','# c <.>','a \\<2>'],
'json':['{','  "a": 1, <1>','  "b": [true, null]','}'],
'none':['a <b> c','+++<u>x</u>+++ d','{foo} e','*b*'],
'erlang':['f(X) -> X. % <1>','g() -> ok. -- <2>']}
OPTS=['%linenums','linenums','start=5','start=0','start=x','highlight=2','highlight=1-2','highlight="1..2,!1"','highlight=2;3','highlight=3-','highlight=1..-1','highlight=',
 'subs=+macros','subs=+quotes','subs=+attributes','subs="verbatim,macros"','subs=-callouts','subs=-specialcharacters','subs=none','subs="specialcharacters,callouts"','subs=callouts','line-comment=%','line-comment=','indent=2','options=nowrap','id=x','role=r','subs="highlight,callouts"','subs=highlight','subs="attributes,highlight"', 'subs=+post_replacements']
documents = []
for i in range(int(sys.argv[2])):
    out=['= D','Author Name' ] if random.random()<.5 else []
    out.append(':source-highlighter: rouge')
    if random.random()<.25: out.append(':rouge-style: '+random.choice(['monokai','github','nope','molokai','base16.dark']))
    if random.random()<.15: out.append(':rouge-css: '+random.choice(['style','class']))
    if random.random()<.25: out.append(':rouge-linenums-mode: '+random.choice(['inline','table']))
    if random.random()<.15: out.append(':source-linenums-option:')
    if random.random()<.15: out.append(':linkcss:')
    if random.random()<.15: out.append(':source-language: java')
    if random.random()<.1: out.append(':icons: font')
    if random.random()<.1: out.append(':prewrap!:')
    if random.random()<.05: out.append(':foo: F*x*')
    out.append('')
    for j in range(random.randint(1,3)):
        lang=random.choice(list(CODE)); L=CODE[lang]
        lines=[random.choice(L) for _ in range(random.randint(0,6))]
        if random.random()<.1: lines.append('')
        opts=random.sample(OPTS,random.choice([0,0,1,1,2,3]))
        l=random.choice([lang,lang,lang,lang+'?opt=1','nolang',''])
        kind=random.choice(['----','----','----','```','....','para','a|'])
        attrs=','.join(['source'+('%linenums' if '%linenums' in opts else ''),l]+[o for o in opts if o!='%linenums'])
        if kind=='```': out+=['```'+l]+lines+['```','']
        elif kind=='para': out+=['['+attrs+']']+([x for x in lines if x] or ['x'])+['']
        elif kind=='a|': out+=['|===','a|','['+attrs+']','----']+lines+['----','|===','']
        else: out+=['['+attrs+']',kind]+lines+[kind,'']
        if random.random()<.4: out+=['<1> one','<.> two','']
    documents.append('\n'.join(out) + '\n')
print(json.dumps(documents))
