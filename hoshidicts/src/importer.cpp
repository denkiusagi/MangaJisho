#include "hoshidicts/importer.hpp"

#include <ankerl/unordered_dense.h>
#include <xxh3.h>
#include <zip.h>
#include <zstd.h>

#include <algorithm>
#include <cstddef>
#include <cstdint>
#include <cstring>
#include <deque>
#include <filesystem>
#include <fstream>
#include <future>
#include <limits>
#include <stdexcept>
#include <string>
#include <string_view>
#include <thread>
#include <vector>

#include "hash/hash.hpp"
#include "json/yomitan_parser.hpp"

namespace {
constexpr uint64_t kMaxArchiveBytes = 1ULL * 1024 * 1024 * 1024;
constexpr uint64_t kMaxArchiveUncompressedBytes = 4ULL * 1024 * 1024 * 1024;
constexpr uint64_t kMaxEntryNameBytes = 4096;
constexpr uint64_t kMaxTotalNameBytes = 16ULL * 1024 * 1024;
constexpr uint64_t kMaxTermMetaBankBytes = 32ULL * 1024 * 1024;
constexpr uint64_t kMaxTermMetaTotalBytes = 2ULL * 1024 * 1024 * 1024;
constexpr uint64_t kMaxTagBankBytes = 8ULL * 1024 * 1024;
constexpr uint64_t kMaxTagTotalBytes = 64ULL * 1024 * 1024;
constexpr uint64_t kMaxMediaFileBytes = 64ULL * 1024 * 1024;
constexpr uint64_t kMaxMediaTotalBytes = 1ULL * 1024 * 1024 * 1024;
constexpr uint64_t kMaxIndexBytes = 2ULL * 1024 * 1024;
constexpr uint64_t kMaxStylesBytes = 8ULL * 1024 * 1024;
constexpr size_t kMaxArchiveEntries = 20000;
constexpr size_t kMaxTermMetaBanks = 512;
constexpr size_t kMaxTagBanks = 512;
constexpr uint64_t kMaxImportedRecords = 5000000;

struct Files {
  std::vector<int> term_banks;
  std::vector<int> meta_banks;
  std::vector<int> tag_banks;
  std::vector<int> media_files;
};

struct ProcessedFile {
  std::vector<char> data;
  std::vector<std::pair<uint64_t, uint64_t>> offsets;
  ankerl::unordered_dense::map<uint64_t, std::vector<char>> glossaries;
  std::vector<std::pair<uint64_t, uint64_t>> glossary_offsets;
  size_t count = 0;
};

struct MediaFile {
  std::string path;
  std::vector<char> blob;
};

void setup_stream_exceptions(std::ofstream& stream) { stream.exceptions(std::ios::failbit | std::ios::badbit); }

std::string read_file_by_index(zip_t* archive, int index, uint64_t max_size) {
  if (zip_entry_openbyindex(archive, index) != 0) {
    throw std::runtime_error("could not open dictionary ZIP entry");
  }

  const uint64_t size = zip_entry_size(archive);
  if (size > max_size || size > std::numeric_limits<size_t>::max()) {
    zip_entry_close(archive);
    throw std::runtime_error("dictionary ZIP entry exceeds its supported size limit");
  }
  std::string buffer;
  buffer.resize(static_cast<size_t>(size));
  ssize_t bytes_read = 0;
  if (size > 0) {
    bytes_read = zip_entry_noallocread(archive, buffer.data(), static_cast<size_t>(size));
  }
  zip_entry_close(archive);

  if (bytes_read < 0 || static_cast<uint64_t>(bytes_read) != size) {
    throw std::runtime_error("could not read complete dictionary ZIP entry");
  }

  return buffer;
}

std::string read_file_by_name(zip_t* archive, const char* name, uint64_t max_size) {
  if (zip_entry_open(archive, name) != 0) {
    return "";
  }

  const uint64_t size = zip_entry_size(archive);
  if (size > max_size || size > std::numeric_limits<size_t>::max()) {
    zip_entry_close(archive);
    throw std::runtime_error(std::string(name) + " exceeds its supported size limit");
  }
  std::string buffer;
  buffer.resize(static_cast<size_t>(size));
  ssize_t bytes_read = 0;
  if (size > 0) {
    bytes_read = zip_entry_noallocread(archive, buffer.data(), static_cast<size_t>(size));
  }
  zip_entry_close(archive);

  if (bytes_read < 0 || static_cast<uint64_t>(bytes_read) != size) {
    throw std::runtime_error(std::string("could not read complete ZIP entry ") + name);
  }

  return buffer;
}

std::optional<MediaFile> read_media_by_index(zip_t* archive, int index) {
  if (zip_entry_openbyindex(archive, index) != 0) {
    return std::nullopt;
  }

  MediaFile out;
  const uint64_t size = zip_entry_size(archive);
  if (size > kMaxMediaFileBytes || size > std::numeric_limits<size_t>::max()) {
    zip_entry_close(archive);
    throw std::runtime_error("dictionary media file exceeds the 64 MiB per-file limit");
  }
  out.path = zip_entry_name(archive);
  out.blob.resize(static_cast<size_t>(size));
  ssize_t bytes_read = 0;
  if (size > 0) {
    bytes_read = zip_entry_noallocread(archive, out.blob.data(), static_cast<size_t>(size));
  }
  zip_entry_close(archive);

  if (bytes_read < 0 || static_cast<uint64_t>(bytes_read) != size) {
    throw std::runtime_error("could not read complete dictionary media file");
  }

  return out;
}

void checked_add(uint64_t& total, uint64_t amount, uint64_t limit, const char* message) {
  if (amount > limit - total) throw std::runtime_error(message);
  total += amount;
}

void validate_archive(zip_t* archive, const std::string& zip_path) {
  std::error_code file_error;
  const uint64_t compressed_size = std::filesystem::file_size(zip_path, file_error);
  if (file_error) throw std::runtime_error("could not determine dictionary ZIP size");
  if (compressed_size > kMaxArchiveBytes) {
    throw std::runtime_error("dictionary ZIP exceeds the 1 GiB compressed size limit");
  }

  const ssize_t total_entries = zip_entries_total(archive);
  if (total_entries < 0) throw std::runtime_error("could not inspect dictionary ZIP entries");
  if (static_cast<uint64_t>(total_entries) > kMaxArchiveEntries) {
    throw std::runtime_error("dictionary ZIP has more than 20000 entries");
  }

  uint64_t total_uncompressed = 0;
  uint64_t total_names = 0;
  uint64_t term_meta_bytes = 0;
  uint64_t tag_bytes = 0;
  uint64_t media_bytes = 0;
  size_t term_meta_banks = 0;
  size_t tag_banks = 0;

  for (ssize_t i = 0; i < total_entries; ++i) {
    if (zip_entry_openbyindex(archive, static_cast<size_t>(i)) != 0) {
      throw std::runtime_error("could not inspect a dictionary ZIP entry");
    }
    const bool is_dir = zip_entry_isdir(archive) == 1;
    const char* raw_name = zip_entry_name(archive);
    const std::string name = raw_name == nullptr ? std::string{} : std::string(raw_name);
    const uint64_t uncompressed = zip_entry_size(archive);
    zip_entry_close(archive);
    if (is_dir) continue;

    if (name.empty() || name.size() > kMaxEntryNameBytes) {
      throw std::runtime_error("dictionary ZIP contains an invalid or excessively long path");
    }
    checked_add(total_names, name.size(), kMaxTotalNameBytes,
                "dictionary ZIP contains too much path metadata");
    checked_add(total_uncompressed, uncompressed, kMaxArchiveUncompressedBytes,
                "dictionary expands beyond the 4 GiB uncompressed size limit");

    const std::string_view view(name);
    const auto slash = view.find_last_of('/');
    const std::string_view base = slash == std::string_view::npos ? view : view.substr(slash + 1);
    if (base == "index.json") {
      if (uncompressed > kMaxIndexBytes) throw std::runtime_error("index.json exceeds the 2 MiB limit");
    } else if (base == "styles.css") {
      if (uncompressed > kMaxStylesBytes) throw std::runtime_error("styles.css exceeds the 8 MiB limit");
    } else if (base.starts_with("term_bank_") || base.starts_with("term_meta_bank_")) {
      if (++term_meta_banks > kMaxTermMetaBanks) {
        throw std::runtime_error("dictionary has more than 512 term/meta banks");
      }
      if (uncompressed > kMaxTermMetaBankBytes) {
        throw std::runtime_error("a term/meta bank exceeds the 32 MiB per-file limit");
      }
      checked_add(term_meta_bytes, uncompressed, kMaxTermMetaTotalBytes,
                  "term/meta banks exceed the 2 GiB total limit");
    } else if (base.starts_with("tag_bank_")) {
      if (++tag_banks > kMaxTagBanks) throw std::runtime_error("dictionary has more than 512 tag banks");
      if (uncompressed > kMaxTagBankBytes) {
        throw std::runtime_error("a tag bank exceeds the 8 MiB per-file limit");
      }
      checked_add(tag_bytes, uncompressed, kMaxTagTotalBytes,
                  "tag banks exceed the 64 MiB total limit");
    } else {
      if (uncompressed > kMaxMediaFileBytes) {
        throw std::runtime_error("a dictionary media file exceeds the 64 MiB per-file limit");
      }
      checked_add(media_bytes, uncompressed, kMaxMediaTotalBytes,
                  "dictionary media exceeds the 1 GiB total limit");
    }
  }
}

Files get_files(zip_t* archive) {
  Files files;
  const ssize_t num_entries = zip_entries_total(archive);
  if (num_entries < 0) {
    return files;
  }

  for (int i = 0; i < num_entries; ++i) {
    if (zip_entry_openbyindex(archive, i) != 0) {
      continue;
    }

    if (zip_entry_isdir(archive) == 1) {
      zip_entry_close(archive);
      continue;
    }

    const char* raw_name = zip_entry_name(archive);
    if (raw_name != nullptr) {
      const std::string_view name(raw_name);
      if (name.starts_with("term_bank_")) {
        files.term_banks.push_back(i);
      } else if (name.starts_with("term_meta_bank_")) {
        files.meta_banks.push_back(i);
      } else if (name.starts_with("tag_bank_")) {
        files.tag_banks.push_back(i);
      } else if (!(name == "styles.css" || name == "index.json")) {
        files.media_files.push_back(i);
      }
    }
    zip_entry_close(archive);
  }

  return files;
}

void write_u8(std::vector<char>& out, uint8_t value) { out.push_back(static_cast<char>(value)); }

void write_u16(std::vector<char>& out, uint16_t value) {
  const size_t old_size = out.size();
  out.resize(old_size + sizeof(uint16_t));
  std::memcpy(out.data() + old_size, &value, sizeof(uint16_t));
}

void write_u32(std::vector<char>& out, uint32_t value) {
  const size_t old_size = out.size();
  out.resize(old_size + sizeof(uint32_t));
  std::memcpy(out.data() + old_size, &value, sizeof(uint32_t));
}

void write_i32(std::vector<char>& out, int32_t value) {
  const size_t old_size = out.size();
  out.resize(old_size + sizeof(int32_t));
  std::memcpy(out.data() + old_size, &value, sizeof(int32_t));
}

void write_u64(std::vector<char>& out, uint64_t value) {
  const size_t old_size = out.size();
  out.resize(old_size + sizeof(uint64_t));
  std::memcpy(out.data() + old_size, &value, sizeof(uint64_t));
}

void write_str(std::vector<char>& out, std::string_view value) {
  if (value.empty()) {
    return;
  }
  const size_t old_size = out.size();
  out.resize(old_size + value.size());
  std::memcpy(out.data() + old_size, value.data(), value.size());
}

void write_bytes(std::vector<char>& out, const void* data, size_t n) {
  const size_t old_size = out.size();
  out.resize(old_size + n);
  std::memcpy(out.data() + old_size, data, n);
}

void radix_sort(std::vector<std::pair<uint64_t, uint64_t>>& offsets) {
  if (offsets.size() < 2) {
    return;
  }

  std::vector<std::pair<uint64_t, uint64_t>> temp(offsets.size());
  auto* src = &offsets;
  auto* dst = &temp;

  for (uint32_t shift = 0; shift < 64; shift += 8) {
    std::array<size_t, 256> pos{};
    for (const auto& entry : *src) {
      pos[(entry.first >> shift) & 0xff]++;
    }

    size_t total = 0;
    for (size_t& p : pos) {
      size_t count = p;
      p = total;
      total += count;
    }

    for (const auto& entry : *src) {
      (*dst)[pos[(entry.first >> shift) & 0xff]++] = entry;
    }

    std::swap(src, dst);
  }
}

ProcessedFile process_term_bank(const std::string& content) {
  ProcessedFile processed;
  if (content.empty()) {
    return processed;
  }

  std::vector<Term> out;
  if (!yomitan_parser::parse_term_bank(content, out)) {
    return processed;
  }

  std::vector<char> compressed;
  ZSTD_CCtx* cctx = ZSTD_createCCtx();
  if (!cctx) {
    return processed;
  }

  for (auto& term : out) {
    const std::string_view glossary = term.glossary.str;
    uint64_t glossary_hash = XXH3_64bits(glossary.data(), glossary.size());
    auto it = processed.glossaries.find(glossary_hash);
    if (it == processed.glossaries.end()) {
      const size_t bound = ZSTD_compressBound(glossary.size());
      compressed.resize(bound);
      const size_t compressed_size =
          ZSTD_compressCCtx(cctx, compressed.data(), bound, glossary.data(), glossary.size(), 0);
      if (ZSTD_isError(compressed_size)) {
        ZSTD_freeCCtx(cctx);
        throw std::runtime_error("failed to compress glossary");
      }
      compressed.resize(compressed_size);
      processed.glossaries.emplace(glossary_hash, compressed);
    }

    uint64_t offset = processed.data.size();
    uint32_t blob_size = processed.glossaries[glossary_hash].size();
    std::string_view expr = term.expression;
    std::string_view reading = term.reading.empty() ? expr : term.reading;
    std::string_view definition_tags = term.definition_tags.value_or("");

    write_u8(processed.data, 0);
    write_u16(processed.data, expr.size());
    write_str(processed.data, expr);
    write_u16(processed.data, reading.size());
    write_str(processed.data, reading);
    write_i32(processed.data, term.score);

    uint64_t glossary_offset = processed.data.size();
    write_u64(processed.data, 0);
    write_u32(processed.data, blob_size);
    processed.glossary_offsets.emplace_back(glossary_hash, glossary_offset);

    write_u8(processed.data, definition_tags.size());
    write_str(processed.data, definition_tags);
    write_u8(processed.data, term.rules.size());
    write_str(processed.data, term.rules);
    write_u8(processed.data, term.term_tags.size());
    write_str(processed.data, term.term_tags);

    processed.offsets.emplace_back(XXH3_64bits(expr.data(), expr.size()), offset);
    if (reading != expr) {
      processed.offsets.emplace_back(XXH3_64bits(reading.data(), reading.size()), offset);
    }
    processed.count++;
  }
  ZSTD_freeCCtx(cctx);

  return processed;
}

ProcessedFile process_meta_bank(const std::string& content) {
  ProcessedFile processed;
  if (content.empty()) {
    return processed;
  }

  std::vector<Meta> out;
  if (!yomitan_parser::parse_meta_bank(content, out)) {
    return processed;
  }

  for (auto& meta : out) {
    uint64_t offset = processed.data.size();
    std::string_view expr = meta.expression;
    std::string_view mode = meta.mode;
    std::string_view data = meta.data.str;

    write_u8(processed.data, 1);
    write_u16(processed.data, expr.size());
    write_str(processed.data, expr);
    write_u8(processed.data, mode.size());
    write_str(processed.data, mode);
    write_u32(processed.data, data.size());
    write_str(processed.data, data);

    processed.offsets.emplace_back(XXH3_64bits(expr.data(), expr.size()), offset);
    processed.count++;
  }

  return processed;
}

void write_terms(std::ofstream& file, std::vector<std::pair<uint64_t, uint64_t>>& offsets, const std::string& zip_path,
                 const std::vector<int>& files, uint64_t& write_offset, ImportResult& result, bool low_ram,
                 const dictionary_importer::ProgressCallback& progress, double progress_start, double progress_end) {
  if (files.empty()) {
    return;
  }

  size_t max_threads =
      low_ram ? 1 : std::max<size_t>(4, static_cast<const unsigned long>(std::thread::hardware_concurrency()));
  std::deque<std::future<ProcessedFile>> threads;
  size_t files_done = 0;

  ankerl::unordered_dense::map<uint64_t, uint64_t> glossaries;
  auto write_processed = [&](ProcessedFile&& processed) {
    files_done++;
    if (progress) {
      progress(progress_start + (progress_end - progress_start) * (static_cast<double>(files_done) / files.size()));
    }
    const uint64_t records = static_cast<uint64_t>(result.term_count) + result.meta_count;
    if (records > kMaxImportedRecords || processed.count > kMaxImportedRecords - records) {
      throw std::runtime_error("dictionary exceeds the 5 million term/meta record limit");
    }
    if (processed.data.empty()) {
      return;
    }

    std::vector<char> glossary_buf;
    for (auto& [hash, compressed] : processed.glossaries) {
      auto [it, inserted] = glossaries.try_emplace(hash, write_offset);
      if (inserted) {
        write_bytes(glossary_buf, compressed.data(), compressed.size());
        write_offset += compressed.size();
      }
    }
    if (!glossary_buf.empty()) {
      file.write(glossary_buf.data(), static_cast<std::streamsize>(glossary_buf.size()));
    }

    for (auto& [hash, pos] : processed.glossary_offsets) {
      uint64_t glossary_offset = glossaries[hash];
      std::memcpy(processed.data.data() + pos, &glossary_offset, sizeof(uint64_t));
    }

    file.write(processed.data.data(), static_cast<std::streamsize>(processed.data.size()));

    for (auto& [hash, offset] : processed.offsets) {
      offsets.emplace_back(hash, offset + write_offset);
    }

    write_offset += processed.data.size();
    result.term_count += processed.count;
  };

  for (int file_index : files) {
    threads.push_back(std::async(std::launch::async, [&zip_path, file_index]() {
      zip_t* archive = zip_open(zip_path.c_str(), 0, 'r');
      if (!archive) {
        return ProcessedFile{};
      }
      std::string content = read_file_by_index(archive, file_index, kMaxTermMetaBankBytes);
      zip_close(archive);
      return process_term_bank(content);
    }));

    if (threads.size() == max_threads) {
      write_processed(threads.front().get());
      threads.pop_front();
    }
  }

  while (!threads.empty()) {
    write_processed(threads.front().get());
    threads.pop_front();
  }
}

void write_meta(std::ofstream& file, std::vector<std::pair<uint64_t, uint64_t>>& offsets, const std::string& zip_path,
                const std::vector<int>& files, uint64_t& write_offset, ImportResult& result, bool low_ram,
                const dictionary_importer::ProgressCallback& progress, double progress_start, double progress_end) {
  if (files.empty()) {
    return;
  }

  size_t max_threads =
      low_ram ? 1 : std::max<size_t>(4, static_cast<const unsigned long>(std::thread::hardware_concurrency()));
  std::deque<std::future<ProcessedFile>> threads;
  size_t files_done = 0;
  auto write_processed = [&](ProcessedFile&& processed) {
    files_done++;
    if (progress) {
      progress(progress_start + (progress_end - progress_start) * (static_cast<double>(files_done) / files.size()));
    }
    const uint64_t records = static_cast<uint64_t>(result.term_count) + result.meta_count;
    if (records > kMaxImportedRecords || processed.count > kMaxImportedRecords - records) {
      throw std::runtime_error("dictionary exceeds the 5 million term/meta record limit");
    }
    if (processed.data.empty()) {
      return;
    }
    file.write(processed.data.data(), static_cast<std::streamsize>(processed.data.size()));

    for (auto& [hash, offset] : processed.offsets) {
      offsets.emplace_back(hash, offset + write_offset);
    }

    write_offset += processed.data.size();
    result.meta_count += processed.count;
  };

  for (int file_index : files) {
    threads.push_back(std::async(std::launch::async, [&zip_path, file_index]() {
      zip_t* archive = zip_open(zip_path.c_str(), 0, 'r');
      if (!archive) {
        return ProcessedFile{};
      }
      std::string content = read_file_by_index(archive, file_index, kMaxTermMetaBankBytes);
      zip_close(archive);
      return process_meta_bank(content);
    }));

    if (threads.size() == max_threads) {
      write_processed(threads.front().get());
      threads.pop_front();
    }
  }

  while (!threads.empty()) {
    write_processed(threads.front().get());
    threads.pop_front();
  }
}

void write_offset_index(std::ostream& file, std::vector<std::pair<uint64_t, uint64_t>>& offsets, uint64_t& write_offset,
                        std::vector<std::pair<uint64_t, uint64_t>>& hash_entries) {
  std::vector<char> offset_buf;
  radix_sort(offsets);
  for (size_t i = 0; i < offsets.size();) {
    size_t j = i + 1;
    while (j < offsets.size() && offsets[j].first == offsets[i].first) {
      j++;
    }

    hash_entries.emplace_back(offsets[i].first, write_offset);

    auto count = static_cast<uint32_t>(j - i);
    write_u32(offset_buf, count);
    for (size_t k = i; k < j; ++k) {
      write_u64(offset_buf, offsets[k].second);
    }

    write_offset += sizeof(uint32_t) + count * sizeof(uint64_t);
    i = j;
  }
  file.write(offset_buf.data(), static_cast<std::streamsize>(offset_buf.size()));
}

size_t write_media(const std::string& path, zip_t* archive, const std::vector<int>& files) {
  if (files.empty()) {
    return 0;
  }

  std::ofstream media(path + "/media.bin", std::ios::binary);
  std::ofstream media_idx(path + "/media.idx", std::ios::binary);
  setup_stream_exceptions(media);
  setup_stream_exceptions(media_idx);

  size_t media_count = 0;
  uint64_t media_bytes = 0;
  std::vector<std::pair<std::string, uint64_t>> index_entries;
  for (int file_index : files) {
    auto media_file = read_media_by_index(archive, file_index);
    if (!media_file.has_value()) {
      continue;
    }

    checked_add(media_bytes, media_file->blob.size(), kMaxMediaTotalBytes,
                "dictionary media exceeds the 1 GiB total limit");
    if (media_file->path.size() > std::numeric_limits<uint16_t>::max() ||
        media_file->blob.size() > std::numeric_limits<uint32_t>::max()) {
      throw std::runtime_error("dictionary media entry cannot be represented in the media index");
    }

    const uint64_t record_start = static_cast<uint64_t>(media.tellp());
    const uint16_t name_size = static_cast<uint16_t>(media_file->path.size());
    const uint32_t data_size = static_cast<uint32_t>(media_file->blob.size());
    media.write(reinterpret_cast<const char*>(&name_size), sizeof(name_size));
    media.write(media_file->path.data(), static_cast<std::streamsize>(media_file->path.size()));
    media.write(reinterpret_cast<const char*>(&data_size), sizeof(data_size));
    if (!media_file->blob.empty()) {
      media.write(media_file->blob.data(), static_cast<std::streamsize>(media_file->blob.size()));
    }

    index_entries.emplace_back(std::move(media_file->path), record_start);
    media_count++;
  }

  std::ranges::sort(index_entries);
  std::vector<char> index_buf;
  write_u32(index_buf, index_entries.size());
  for (const auto& [name, offset] : index_entries) {
    write_u64(index_buf, offset);
  }

  media_idx.write(index_buf.data(), static_cast<std::streamsize>(index_buf.size()));
  return media_count;
}

bool has_materialized_output(const std::filesystem::path& path) {
  return std::filesystem::is_regular_file(path / ".hoshidicts_1") ||
         std::filesystem::is_regular_file(path / ".hoshidicts_2") ||
         (std::filesystem::is_regular_file(path / "index.json") &&
          std::filesystem::is_regular_file(path / "blobs.bin") &&
          std::filesystem::is_regular_file(path / "hash.table"));
}
}

ImportResult dictionary_importer::import(const std::string& zip_path, const std::string& output_dir, bool low_ram,
                                         const ProgressCallback& progress) {
  ImportResult result;
  auto report = [&progress](double p) {
    if (progress) {
      progress(p);
    }
  };
  report(0.0);
  zip_t* archive = nullptr;
  try {
    archive = zip_open(zip_path.c_str(), 0, 'r');
    if (!archive) {
      throw std::runtime_error("failed to open zip");
    }
    validate_archive(archive, zip_path);

    std::string index_content = read_file_by_name(archive, "index.json", kMaxIndexBytes);
    if (index_content.empty()) {
      throw std::runtime_error("could not find or read index.json");
    }

    Index index;
    if (!yomitan_parser::parse_index(index_content, index)) {
      throw std::runtime_error("failed to parse index.json");
    }

    if (index.title.empty()) {
      throw std::runtime_error("dictionary title is empty");
    }

    result.title = index.title;
    result.storage_path = (std::filesystem::path(output_dir) / result.title).lexically_normal().string();
    report(0.03);

    std::filesystem::path dict_path = result.storage_path;
    std::string path = dict_path.string();
    std::filesystem::create_directories(dict_path);

    if (glz::write_file_json(index, path + "/index.json", std::string{})) {
      throw std::runtime_error("failed to write index.json");
    }

    std::string styles = read_file_by_name(archive, "styles.css", kMaxStylesBytes);
    if (!styles.empty()) {
      std::ofstream styles_file(path + "/styles.css", std::ios::binary);
      setup_stream_exceptions(styles_file);
      styles_file.write(styles.data(), static_cast<std::streamsize>(styles.size()));
    }

    const Files files = get_files(archive);
    report(0.05);
    const size_t total_banks = files.term_banks.size() + files.meta_banks.size();
    std::future<size_t> media_thread = std::async(std::launch::async, [&path, archive, &files = files.media_files]() {
      return write_media(path, archive, files);
    });

    std::ofstream blobs(path + "/blobs.bin", std::ios::binary);
    setup_stream_exceptions(blobs);
    std::vector<std::pair<uint64_t, uint64_t>> offsets;
    uint64_t write_offset = 0;
    const double term_span = 0.05 + 0.70 * (total_banks > 0 ? static_cast<double>(files.term_banks.size()) / total_banks : 0.0);
    write_terms(blobs, offsets, zip_path, files.term_banks, write_offset, result, low_ram, progress, 0.05, term_span);
    write_meta(blobs, offsets, zip_path, files.meta_banks, write_offset, result, low_ram, progress, term_span,
               0.75);
    if (offsets.empty()) {
      throw std::runtime_error("empty dictionary");
    }

    report(0.78);
    std::vector<std::pair<uint64_t, uint64_t>> hash_entries;
    write_offset_index(blobs, offsets, write_offset, hash_entries);
    std::vector<std::pair<uint64_t, uint64_t>>().swap(offsets);

    report(0.82);
    hash::linear table;
    table.build(hash_entries);
    table.save(path + "/hash.table");
    table.free();

    result.media_count = media_thread.get();
    report(0.97);

    std::ofstream sui(path + "/.hoshidicts_2", std::ios::binary);
    result.success = true;
    report(1.0);
  } catch (const std::exception& e) {
    result.success = false;
    result.errors.emplace_back(e.what());
  }

  if (archive) {
    zip_close(archive);
  }

  if (!result.storage_path.empty()) {
    const std::filesystem::path storage_path(result.storage_path);
    if (!result.success && has_materialized_output(storage_path)) {
      result.success = true;
      result.errors.clear();
    }

    if (!result.success) {
      std::filesystem::remove_all(storage_path);
    }
  }

  return result;
}
