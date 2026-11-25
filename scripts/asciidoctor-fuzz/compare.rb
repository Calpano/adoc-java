# frozen_string_literal: true

# Their side of fuzz.sh: compare.rb LIB_DIR DOCUMENTS OURS BASE_DIR main|release
ENV['SOURCE_DATE_EPOCH'] = '0'
ENV['TZ'] = 'UTC'
ENV['HOME'] = '/home/user'
require 'json'
require 'logger'
require 'timeout'
lib, documents, ours, base, version = ARGV
$LOAD_PATH.unshift lib
require File.join lib, 'asciidoctor.rb'
LOG = Asciidoctor::LoggerManager.logger = Asciidoctor::MemoryLogger.new
LOG.level = Logger::DEBUG
Asciidoctor::Converter.for 'docbook5'
Asciidoctor::Converter::DocBook5Converter.class_eval { def asciimath_available? = false }
LABELS = { WARN: 'WARNING', FATAL: 'FAILED' }
documents = JSON.parse File.read documents
ours = (JSON.parse File.read ours)[version]
base = File.realpath base
kinds = {}
failed = 0
different = []

documents.each_with_index do |doc, i|
  LOG.clear
  opts = { safe: doc['safe'], standalone: doc['standalone'], base_dir: base, attributes: { 'linkcss' => '' } }
  opts[:backend] = doc['backend']
  opts[:doctype] = doc['doctype'] if doc['doctype']
  html = begin
    Timeout.timeout(20) { Asciidoctor.convert doc['source'].dup, opts }
  rescue StandardError, NotImplementedError, LoadError, Timeout::Error
    failed += 1
    next
  end
  log = LOG.messages.map {|m| %(#{LABELS[m[:severity]] || m[:severity]}: #{String === m[:message] ? m[:message] : m[:message].inspect}) }
  log.each {|m| kinds[m.gsub(/\S+: line \d+/, '').gsub(/\d+/, '')[0, 48]] = true }
  different << [doc, html.to_s, log, ours[i]] unless html.to_s == ours[i]['html'] && log == ours[i]['log']
end

puts %(#{version}: #{documents.size - failed} compared, #{different.size} differ; #{failed} that Asciidoctor fails on, #{kinds.size} kinds of message)
different.first(10).each do |doc, html, log, our|
  puts '', JSON.generate(doc)
  [[log, our['log']], [html.split("\n", -1), our['html'].split("\n", -1)]].each do |theirs, mine|
    at = (0...[theirs.size, mine.size].max).find {|k| theirs[k] != mine[k] }
    puts %(  theirs #{theirs[at].to_s[0, 200]}), %(  ours   #{mine[at].to_s[0, 200]}) if at
  end
end
