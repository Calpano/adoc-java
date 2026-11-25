# frozen_string_literal: true

# Turns recorded documents into the committed corpus.
#
#   ruby build.rb prepare RECORDED DOCTEST_DIR RECORDED_TEST_DIR > prepared.jsonl
#   ruby build.rb merge PREPARED MAIN_RENDERED RELEASE_RENDERED OUT_DIR BASE_DIR
require 'json'
require 'fileutils'

# Highlighters that run inside Asciidoctor, as Ruby libraries.
RUBY_HIGHLIGHTER = /source-highlighter["=:> ]+(?:coderay|pygments|rouge)|:source-highlighter: (?:coderay|pygments|rouge)/

def why_not rec, test_dir
  opts = rec['options']
  backend = (opts['backend'] || opts.dig('attributes', 'backend') || opts.dig('attributes', 'backend!') || 'html5').to_s
  text = rec['source'] + JSON.generate(opts)
  return 'backend' unless %w(html5 html xhtml xhtml5 docbook docbook5).include?(backend) && rec['source'] !~ /^:backend: (?!x?html|docbook)/
  return 'man page' if text =~ /doctype"?:\s*"?manpage/
  return 'highlighter' if text =~ RUBY_HIGHLIGHTER
  return 'network' if text.include? 'allow-uri-read'
  return 'directory' unless opts['base_dir'].nil? || opts['base_dir'] == test_dir || opts['base_dir'].start_with?(test_dir + '/')
  return 'paths' if (rec['source'] + JSON.generate(opts['attributes'])).include? File.dirname test_dir
  return 'templates' if text =~ /template[-_]/
  nil
end

case ARGV.shift
when 'prepare'
  recorded, doctest, test_dir = ARGV
  seen = {}
  dropped = Hash.new 0
  names = Hash.new 0
  emit = lambda do |group, name, source, opts, dir|
    id = [source, opts, dir]
    next if seen[id]
    seen[id] = true
    key = %(#{group}/#{name})
    n = (names[key] += 1)
    key = %(#{key}-#{n}) if n > 1
    puts JSON.generate(key: key, source: source, options: opts, dir: dir)
  end
  File.foreach recorded do |line|
    rec = JSON.parse line
    if (why = why_not rec, test_dir)
      dropped[why] += 1
      next
    end
    # Every document is rendered as DocBook anyway, so those that were meant to be are not special.
    opts = rec['options'].reject {|k, v| k == 'base_dir' || (k == 'backend' && v.start_with?('docbook')) }
    opts['attributes'] = opts['attributes'].reject {|k, v| k == 'backend' && v.to_s.start_with?('docbook') } if opts['attributes']
    base = rec['options']['base_dir']
    dir = base ? 'test' + base.delete_prefix(test_dir) : '.'
    klass, test = rec['test'].split '/', 2
    emit[klass.split('::')[2].delete_prefix('Test').gsub(/(?<=[a-z])(?=[A-Z])/, '-').downcase, [klass.split('::').drop(3).map {|c| c.delete_prefix 'Test' }, test.delete_prefix('test_')].flatten.join('.'), rec['source'], opts, dir]
  end
  Dir[File.join doctest, 'data/examples/asciidoc/*.adoc'].sort.each do |file|
    # An example starts with a comment naming it, and its options and description below.
    (File.read file).split(/^(?=\/\/ \.\S)/).each do |part|
      next unless part =~ /\A\/\/ \.(\S+)\n((?:\/\/.*\n)*)(.*)\z/m
      name, source = $1, $3.strip
      emit['doctest', %(#{File.basename file, '.adoc'}.#{name}), source, {}, '.'] unless source.empty?
    end
  end
  # What we found ourselves to be different once; see scripts/asciidoctor-fuzz.
  (JSON.parse File.read File.join __dir__, 'found.json').each {|c| emit['found', c['name'], c['source'], c['options'], '.'] }
  warn %(left out: #{dropped.map {|k, v| "#{k} #{v}" }.join ', '})
when 'merge'
  prepared, main, release, out, base = ARGV
  rendered = [main, release].map {|f| (File.foreach f).to_h {|l| r = JSON.parse l; [r['key'], r] } }
  base = File.realpath base
  log_of = ->(r, name = 'log') { r[name].map {|m| m.gsub base, '{base}' } }
  groups = Hash.new {|h, k| h[k] = [] }
  skipped = 0
  (File.foreach prepared).each do |line|
    rec = JSON.parse line
    both = rendered.map {|h| h[rec['key']] }
    m, r = both.map {|h| h['html'] }
    if m.nil? || m.include?(base)
      skipped += 1
      next
    end
    group, name = rec['key'].split '/', 2
    entry = { 'name' => name, 'options' => rec['options'], 'dir' => rec['dir'] }
    entry.delete 'options' if entry['options'].empty?
    entry.delete 'dir' if entry['dir'] == '.'
    entry['source'] = rec['source'].split "\n", -1
    entry['main'] = m.split "\n", -1
    # Only where the versions differ; null where the release cannot convert it.
    entry['release'] = r && (r.split "\n", -1) unless r == m
    main_log, release_log = both.map {|h| log_of[h] }
    entry['main-log'] = main_log unless main_log.empty?
    entry['release-log'] = release_log unless release_log == main_log
    main_docbook, release_docbook = both.map {|h| h['docbook'] }
    unless main_docbook.nil? || main_docbook.include?(base)
      entry['docbook'] = main_docbook.split "\n", -1
      entry['docbook-release'] = release_docbook && (release_docbook.split "\n", -1) unless release_docbook == main_docbook
      # Only where it is not what is logged for HTML.
      main_docbook_log, release_docbook_log = both.map {|h| log_of[h, 'docbook-log'] }
      entry['docbook-main-log'] = main_docbook_log unless main_docbook_log == main_log
      entry['docbook-release-log'] = release_docbook_log unless release_docbook_log == release_log
    end
    groups[group] << entry
  end
  FileUtils.rm_rf out
  FileUtils.mkdir_p out
  groups.sort.each {|group, entries| File.write File.join(out, "#{group}.json"), JSON.pretty_generate(entries) + "\n" }
  all = groups.values.flatten
  puts %(#{all.size} cases in #{groups.size} files; #{all.count {|e| e.key? 'release' }} differ between main and release; #{all.count {|e| e.key? 'main-log' }} log something; #{skipped} without usable output)
end
