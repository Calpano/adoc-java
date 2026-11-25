$LOAD_PATH.unshift ARGV[0]; require 'asciidoctor'; require 'asciidoctor/extensions'; require 'logger'
L=Asciidoctor::LoggerManager.logger=Asciidoctor::MemoryLogger.new; L.level=Logger::DEBUG
Asciidoctor::Extensions.register do
 preprocessor { process {|doc,reader| l=reader.readlines; reader.unshift_lines l.map{|x| x.sub('REPLACE','replaced')}; reader } }
 tree_processor { process {|doc| doc.find_by(context: :paragraph).each{|b| b.lines.map!{|l| l.sub('again','AGAIN')}}; nil } }
 postprocessor { process {|doc,out| out.sub('replaced','REPLACED') } }
 docinfo_processor { at_location :head; process {|doc| '<meta name="x">' } }
 docinfo_processor { at_location :footer; process {|doc| '<!-- foot -->' } }
 include_processor { handles? {|t| t.end_with? '.thing'}; process {|doc,reader,target,attrs| reader.push_include ["line a={a}","from #{target} #{attrs['a']}"], target, target, 1, attrs; reader } }
 block(:shout){ named :shout; on_contexts :paragraph, :example, :open; parse_content_as :simple; positional_attributes 'times'; default_attrs 'vol'=>'1'; process {|parent,reader,attrs| create_paragraph parent, reader.read_lines.map(&:upcase)+["t=#{attrs['times']} v=#{attrs['vol']} c=#{attrs['cloaked-context']}"], attrs } }
 block(:wrap){ named :wrap; on_contexts :open; process {|parent,reader,attrs| b=create_open_block parent, nil, {'role'=>'wrapped'}; b.content_model=:compound; parse_content b, reader; b } }
 block(:gone){ named :gone; on_contexts :listing; process {|p,r,a| nil } }
 block(:capt){ named :capt; on_contexts :listing; parse_content_as :verbatim; process {|p,r,a| create_listing_block p, r.read_lines+['# more'], a } }
 inline_macro(:emo){ named :emo; process {|parent,target,attrs| create_inline parent, :quoted, "(#{target}#{attrs['size']})", type: :strong } }
 inline_macro(:label){ named :label; format :short; parse_content_as :text; process {|parent,target,attrs| create_inline_pass parent, %(<b>#{target}|#{attrs['text']}</b>) } }
 inline_macro(:gh){ named :gh; match(/gh#(\d+)/); process {|parent,target,attrs| create_anchor parent, "##{target}", type: :link, target: "http://x/#{target}" } }
 block_macro(:gist){ named :gist; process {|parent,target,attrs| next if target=='none'; create_pass_block parent, %(<script src="#{target}" lang="#{attrs['lang']}"></script>), attrs } }
 block_macro(:text){ named :text; parse_content_as :text; process {|parent,target,attrs| create_paragraph parent, "#{target}=#{attrs['text']} *b*", {} } }
end
puts Asciidoctor.convert(File.read(ARGV[1]), safe: 1, standalone: ARGV[2]=='s', attributes:{'linkcss'=>'','reproducible'=>''})
L.messages.each{|m| puts "LOG #{m[:severity]} #{m[:message].is_a?(String) ? m[:message] : m[:message].inspect}"}
