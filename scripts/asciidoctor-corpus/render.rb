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
# As without the gem that makes MathML of AsciiMath.
Asciidoctor::Converter.for 'docbook5'
Asciidoctor::Converter::DocBook5Converter.class_eval { def asciimath_available? = false }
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

def convert rec, base, backend = nil
  LOG.clear
  opts = options_for rec, base
  opts[:backend] = backend if backend
  html = begin
    Timeout.timeout(20) { Asciidoctor.convert rec['source'], opts }
  rescue StandardError, NotImplementedError, LoadError, Timeout::Error
    nil
  end
  log = LOG.messages.map {|m| %(#{LABELS[m[:severity]] || m[:severity]}: #{String === m[:message] ? m[:message] : m[:message].inspect}) }
  [(String === html ? html : nil), log]
end

$stdin.each_line do |line|
  rec = JSON.parse line
  html, log = convert rec, base
  docbook, docbook_log = convert rec, base, 'docbook5'
  manpage, manpage_log = convert rec, base, 'manpage'
  $stdout.puts JSON.generate('key' => rec['key'], 'html' => html, 'log' => log, 'docbook' => docbook, 'docbook-log' => docbook_log,
    'manpage' => manpage, 'manpage-log' => manpage_log)
end
