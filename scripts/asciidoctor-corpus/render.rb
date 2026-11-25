# frozen_string_literal: true

# Renders recorded documents with the Asciidoctor in a given lib directory.
#
#   ruby render.rb LIB_DIR BASE_DIR < recorded.jsonl > rendered.jsonl
#
# What it logs is kept too, at every level. The clock is fixed and the stylesheet linked, so that the same input gives the same output.
ENV['SOURCE_DATE_EPOCH'] = '0'
ENV['TZ'] = 'UTC'
require 'json'
require 'logger'
require 'timeout'
lib, base = ARGV
$LOAD_PATH.unshift lib
require File.join(lib, 'asciidoctor.rb')
LOG = Asciidoctor::LoggerManager.logger = Asciidoctor::MemoryLogger.new
LOG.level = Logger::DEBUG
LABELS = { WARN: 'WARNING', FATAL: 'FAILED' }

def options_for rec, base
  kept = rec['options']
  opts = { safe: kept['safe'] || Asciidoctor::SafeMode::SECURE }
  opts[:standalone] = true if kept['standalone'] || kept['header_footer']
  opts[:doctype] = kept['doctype'] if kept['doctype']
  opts[:backend] = kept['backend'] if kept['backend']
  opts[:base_dir] = File.join base, rec['dir']
  attrs = (kept['attributes'] || {}).dup
  attrs['linkcss'] = '' if opts[:standalone] && attrs.keys.none? {|k| k.start_with? 'linkcss' }
  opts[:attributes] = attrs
  opts
end

$stdin.each_line do |line|
  rec = JSON.parse line
  LOG.clear
  html = begin
    Timeout.timeout(20) { Asciidoctor.convert rec['source'], (options_for rec, base) }
  rescue StandardError, NotImplementedError, LoadError, Timeout::Error
    nil
  end
  log = LOG.messages.map {|m| %(#{LABELS[m[:severity]] || m[:severity]}: #{String === m[:message] ? m[:message] : m[:message].inspect}) }
  $stdout.puts JSON.generate('key' => rec['key'], 'html' => (String === html ? html : nil), 'log' => log)
end
